package com.livephoto.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

import com.livephoto.LivePhotoMod;
import com.livephoto.compat.Capture;
import com.livephoto.compat.GuiCompat;
import com.livephoto.compat.HudCompat;
import com.livephoto.item.ModItems;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/**
 * 连续抓帧的"卷片器"。
 *
 * 手里拿着相机时一直在录最近几秒（环形缓冲）。
 * 按下快门：留住历史帧、再录一小段、同时抓一张全分辨率静帧。
 *
 * 帧的去向有两条路：
 *   - 有 ffmpeg：直接流进编码器（VideoPipe），边拍边压，不落 PNG；
 *   - 没有 ffmpeg：退化成把 PNG 存下来，之后再压。
 *
 * ⚠️ 性能是这个类的主线：每抓一帧都是整屏回读（2560×1377 ≈ 13 MB），
 * 一秒钟抓几十次，谁都顶不住。所以这里有三道闸：
 *   1. 抓帧输出尺寸按比例压到 ≤1280×720（自己采样，见 FrameGrabber），不做全分辨率回读；
 *   2. 环形缓冲有内存上限（{@link #HISTORY_BYTES}），超了就丢最老的帧；
 *   3. 背压：上一帧还没采样完，这一帧直接跳过，绝不排队。
 */
public final class FrameRecorder {
	private static LivePhotoSettings SETTINGS = LivePhotoSettings.load();

	// 这些不是 final：设置界面里改完可以立刻生效
	public static int TICKS_PER_FRAME;
	public static int FRAME_W;
	public static int FRAME_H;
	/** 视频帧率（设置里选的 5/10/20/30/60/120） */
	public static int FPS;
	/** 实际抓帧频率，最多 20（游戏只有 20 tick/秒） */
	public static int CAPTURE_FPS;
	/** 一个抓到的帧在视频里重复几次（60fps 视频 + 20 次/秒抓帧 = 3） */
	private static int FRAME_REPEAT = 1;

	/** 环形缓冲最多吃多少内存（字节） */
	private static final long HISTORY_BYTES = 96L * 1024 * 1024;

	/** 按下快门之后还要录多久（tick） */
	private static int AFTER_TICKS;
	/** 环形缓冲最多存几帧；预录关着就是 0，拿着相机根本不抓帧 */
	private static int HISTORY_FRAMES;

	static {
		applyTiming();
	}

	/** 由 fps / 前后秒数推出来的东西都在这儿算 */
	private static void applyTiming() {
		FRAME_W = SETTINGS.width;
		FRAME_H = SETTINGS.height;
		FPS = Math.max(1, SETTINGS.fps);

		// 抓帧最多 20 次/秒；挑一个能整除视频帧率、也能整除 20 的频率，
		// 这样"抓一帧、重复 N 次"刚好凑出目标帧率（30 → 10×3，60 → 20×3，120 → 20×6）
		int capture = Math.min(20, FPS);

		while (capture > 1 && (FPS % capture != 0 || 20 % capture != 0)) {
			capture--;
		}

		CAPTURE_FPS = capture;
		TICKS_PER_FRAME = 20 / capture;
		FRAME_REPEAT = Math.max(1, FPS / capture);

		AFTER_TICKS = Math.max(1, Math.round(SETTINGS.afterSeconds * 20.0F));
		HISTORY_FRAMES = Math.max(0, Math.round(SETTINGS.preRollSeconds * CAPTURE_FPS));
	}

	/** 重新读配置并应用（设置界面点"完成"时调用） */
	public static void applySettings() {
		SETTINGS = LivePhotoSettings.load();
		applyTiming();

		// 尺寸变了，桶里旧尺寸的帧不能再混进来
		clearHistory();
	}

	private static final Deque<NativeImage> history = new ArrayDeque<>();
	private static long historyBytes;
	/** "预录缓冲被内存上限削了"这条日志的限流时间 */
	private static long lastTrimLog;

	private static int tickCounter;
	private static int afterTicksLeft = -1;

	/** 流式模式下的状态 */
	private static VideoPipe pipe;
	private static Path photoDir;
	private static int shutterFrameCount;

	/** 没有 ffmpeg 时才会用到 */
	private static List<NativeImage> shutterBefore;
	private static List<NativeImage> shutterAfter;

	private static NativeImage stillImage;

	/** 抓帧尺寸日志：尺寸变了才打一条 */
	private static String lastSizeTag;

	/** 抓帧耗时统计（config/livephoto-debug.txt 存在时才启用） */
	private static Boolean debugStats;
	private static long statCount;
	private static long statDropped;
	private static long statNanos;
	private static long statSampleNanos;
	private static long statMaxNanos;
	private static long statMaxSampleNanos;
	private static long statWindowStart = System.currentTimeMillis();

	private FrameRecorder() {
	}

	public static void tick(Minecraft client) {
		if (client.player == null || client.level == null) {
			discardAll();
			return;
		}

		maybeShowFirstHint(client);

		if (afterTicksLeft >= 0) {
			if (afterTicksLeft % TICKS_PER_FRAME == 0) {
				grab(client, FrameRecorder::addAfterFrame);
			}

			afterTicksLeft--;

			if (afterTicksLeft < 0) {
				finish();
			}

			return;
		}

		boolean holding = client.player.getMainHandItem().getItem() == ModItems.CAMERA;

		// 预录为 0：拿着相机什么都不抓，按下快门之后才开始录
		if (HISTORY_FRAMES <= 0) {
			clearHistory();
			return;
		}

		if (!holding) {
			clearHistory();
			return;
		}

		tickCounter++;

		if (tickCounter % TICKS_PER_FRAME == 0) {
			grab(client, FrameRecorder::pushHistory);
		}
	}

	/** 第一次拿到相机时提示一次怎么用（每台机器只提示一次） */
	private static void maybeShowFirstHint(Minecraft client) {
		if (client.player.getMainHandItem().getItem() != ModItems.CAMERA) {
			return;
		}

		Path marker = client.gameDirectory.toPath().resolve("config").resolve("livephoto-hint.txt");

		if (hintShown == null) {
			hintShown = Files.isRegularFile(marker);
		}

		if (hintShown) {
			return;
		}

		hintShown = true;

		try {
			Files.writeString(marker, "1", StandardCharsets.UTF_8);
		} catch (IOException ignored) {
			// 写不出来就下次再提示，不影响功能
		}

		client.player.sendOverlayMessage(Component.literal("右键拍照 · 蹲下右键打开设置")
				.withStyle(ChatFormatting.GOLD));
	}

	/** 按下快门 */
	public static void shutter() {
		if (afterTicksLeft >= 0) {
			return;
		}

		Path root = Minecraft.getInstance().gameDirectory.toPath().resolve("livephoto");
		photoDir = root.resolve("photo-" + System.currentTimeMillis());

		RenderTarget target = GuiCompat.mainRenderTarget(Minecraft.getInstance());
		int[] size = videoSize(target);

		pipe = VideoPipe.start(photoDir, size[0], size[1], FPS, SETTINGS.keepFrames);

		if (pipe != null) {
			// 历史帧直接进编码器，不进内存列表
			shutterFrameCount = history.size() * FRAME_REPEAT;

			for (NativeImage frame : history) {
				pipe.offer(frame, FRAME_REPEAT);
			}

			history.clear();
			historyBytes = 0;
			shutterBefore = null;
			shutterAfter = null;
		} else {
			shutterBefore = new ArrayList<>(history);
			history.clear();
			historyBytes = 0;
			shutterAfter = new ArrayList<>();
			shutterFrameCount = shutterBefore.size() * FRAME_REPEAT;
		}

		afterTicksLeft = AFTER_TICKS;
		grabStill();
	}

	/** 抓一张全分辨率静帧（照片本体，只抓一次，代价可忽略） */
	private static void grabStill() {
		Minecraft client = Minecraft.getInstance();

		if (client.player == null) {
			return;
		}

		RenderTarget target = GuiCompat.mainRenderTarget(client);
		int width = target.width;
		int height = target.height;

		if (width <= 0 || height <= 0) {
			return;
		}

		int downscale = 1;

		if (SETTINGS.stillWidth > 0 && width > SETTINGS.stillWidth) {
			downscale = Math.min(8, Math.max(1, width / SETTINGS.stillWidth));

			if (width % downscale != 0 || height % downscale != 0) {
				downscale = 1;
			}
		}

		try {
			Screenshot.takeScreenshot(target, downscale, image -> {
				NativeImage previous = stillImage;
				stillImage = image;

				if (previous != null) {
					closeQuietly(previous);
				}
			});
		} catch (Throwable t) {
			LivePhotoMod.LOGGER.warn("抓静帧失败", t);
		}
	}

	static NativeImage takeStill() {
		NativeImage image = stillImage;
		stillImage = null;
		return image;
	}

	/** 环形缓冲的容量控制：按帧数 + 按内存，两条线都封顶 */
	private static void pushHistory(NativeImage frame) {
		history.addLast(frame);
		historyBytes += frameBytes(frame);

		boolean overMemory = historyBytes > HISTORY_BYTES && history.size() > 1;

		while (!history.isEmpty() && (history.size() > HISTORY_FRAMES || overMemory)) {
			NativeImage dropped = history.removeFirst();
			historyBytes -= frameBytes(dropped);
			closeQuietly(dropped);
			overMemory = historyBytes > HISTORY_BYTES && history.size() > 1;
		}

		// 想要 5 秒但内存装不下时，说清楚实际留了多少，免得以为是 bug
		if (history.size() < HISTORY_FRAMES && System.currentTimeMillis() - lastTrimLog > 5000L) {
			lastTrimLog = System.currentTimeMillis();
			NativeImage sample = history.peekFirst();

			LivePhotoMod.LOGGER.info("预录缓冲到上限了：实际只留 {} 帧（约 {} 秒，每帧 {}×{}），想留更久就降分辨率或帧率",
					history.size(), String.format("%.1f", history.size() / (float) CAPTURE_FPS),
					sample == null ? 0 : sample.getWidth(), sample == null ? 0 : sample.getHeight());
		}
	}

	private static long frameBytes(NativeImage image) {
		return (long) image.getWidth() * image.getHeight() * 4L;
	}

	/**
	 * 这次实际抓多大的帧（**输出**尺寸）。
	 *
	 * 采样是自己做的，不需要像 `Screenshot` 那样凑"能整除屏幕"的倍数
	 * （那要求碰到 2560×1377 这种奇数尺寸就只剩全分辨率一条路），
	 * 所以这里可以按比例算出任意尺寸，取偶数（x264 要求）。
	 *
	 * 设置成"跟屏幕"就是**屏幕原生分辨率**（最清晰，也最吃性能）；
	 * 选具体尺寸（960/1280/1920）就按那个宽度等比缩。
	 */
	private static int[] videoSize(RenderTarget target) {
		int screenW = target.width;
		int screenH = target.height;

		if (screenW <= 0 || screenH <= 0) {
			return new int[] { 1280, 720 };
		}

		double scale = 1.0D;

		if (FRAME_W > 0 && FRAME_H > 0) {
			scale = Math.min(1.0D, Math.min(FRAME_W / (double) screenW, FRAME_H / (double) screenH));
		}

		int width = Math.max(2, (int) Math.round(screenW * scale)) & ~1;
		int height = Math.max(2, (int) Math.round(screenH * scale)) & ~1;
		return new int[] { width, height };
	}

	private static void grab(Minecraft client, Consumer<NativeImage> sink) {
		RenderTarget target = GuiCompat.mainRenderTarget(client);

		if (target.width <= 0 || target.height <= 0) {
			return;
		}

		int[] size = videoSize(target);

		logCaptureSize(target, size);

		long requestedAtNanos = System.nanoTime();

		boolean sent = Capture.grab(target, size[0], size[1], frame -> {
			recordCaptureStat(System.nanoTime() - requestedAtNanos, Capture.lastSampleNanos(), frame);

			try {
				sink.accept(frame);
			} catch (Throwable t) {
				LivePhotoMod.LOGGER.warn("处理帧失败，这一帧跳过", t);
			}
		});

		if (!sent) {
			// 上一帧还在路上：这一帧直接丢，绝不排队
			recordDroppedCapture();
		}
	}

	/** 屏幕尺寸 / 抓帧尺寸变化时打一条，方便对上日志 */
	private static void logCaptureSize(RenderTarget target, int[] size) {
		String tag = target.width + "x" + target.height + "->" + size[0] + "x" + size[1];

		if (tag.equals(lastSizeTag)) {
			return;
		}

		lastSizeTag = tag;
		LivePhotoMod.LOGGER.info("抓帧尺寸：屏幕 {}×{} → 采样 {}×{}（每帧约 {} MB）",
				target.width, target.height, size[0], size[1],
				String.format("%.1f", size[0] * (long) size[1] * 4 / 1024.0 / 1024.0));
	}

	/**
	 * 抓帧耗时统计（只写进日志，不参与逻辑）。
	 * 只有 config/livephoto-debug.txt 存在时才打，免得平时刷屏。
	 */
	private static void recordCaptureStat(long latencyNanos, long sampleNanos, NativeImage image) {
		if (!debugStatsEnabled()) {
			return;
		}

		statCount++;
		statNanos += latencyNanos;
		statSampleNanos += sampleNanos;
		statMaxSampleNanos = Math.max(statMaxSampleNanos, sampleNanos);
		statMaxNanos = Math.max(statMaxNanos, latencyNanos);

		long now = System.currentTimeMillis();

		if (now - statWindowStart < 5000L) {
			return;
		}

		double seconds = (now - statWindowStart) / 1000.0;
		LivePhotoMod.LOGGER.info(
				"抓帧统计：{} 次成功 / {} 次跳过（{} 秒，{} 次/秒）；采样平均 {} ms（最大 {}），请求→采样平均 {} ms；帧 {}×{}",
				statCount, statDropped, String.format("%.1f", seconds),
				String.format("%.1f", statCount / seconds),
				String.format("%.1f", statSampleNanos / (double) Math.max(1, statCount) / 1e6),
				String.format("%.1f", statMaxSampleNanos / 1e6),
				String.format("%.1f", statNanos / (double) Math.max(1, statCount) / 1e6),
				image == null ? 0 : image.getWidth(), image == null ? 0 : image.getHeight());

		statCount = 0;
		statDropped = 0;
		statNanos = 0;
		statSampleNanos = 0;
		statMaxNanos = 0;
		statMaxSampleNanos = 0;
		statWindowStart = now;
	}

	private static boolean debugStatsEnabled() {
		if (debugStats == null) {
			try {
				debugStats = Files.isRegularFile(Minecraft.getInstance().gameDirectory.toPath()
						.resolve("config").resolve("livephoto-debug.txt"));
			} catch (Throwable t) {
				debugStats = Boolean.FALSE;
			}
		}

		return debugStats;
	}

	/** 上一帧还在路上导致这一帧被跳过时记一笔（只影响日志） */
	private static void recordDroppedCapture() {
		if (!debugStatsEnabled()) {
			return;
		}

		statDropped++;
	}

	private static void closeQuietly(NativeImage image) {
		try {
			if (image != null && !image.isClosed()) {
				image.close();
			}
		} catch (Throwable ignored) {
			// 关不掉算了
		}
	}

	/** 快门的"之后"阶段收帧：有编码器就直通，没有就攒进列表 */
	private static void addAfterFrame(NativeImage frame) {
		if (pipe != null) {
			pipe.offer(frame, FRAME_REPEAT);
			return;
		}

		if (shutterAfter == null) {
			closeQuietly(frame);
			return;
		}

		shutterAfter.add(frame);
	}

	private static void finish() {
		afterTicksLeft = -1;

		NativeImage still = takeStill();

		if (pipe != null) {
			VideoPipe current = pipe;
			Path dir = photoDir;

			pipe = null;
			photoDir = null;

			// 等 ffmpeg 收尾（在后台线程做，别卡渲染线程）
			PhotoFiles.finalizeStreamed(current, dir, still, FPS, shutterFrameCount);
			return;
		}

		List<NativeImage> before = shutterBefore;
		List<NativeImage> after = shutterAfter == null ? new ArrayList<>() : new ArrayList<>(shutterAfter);

		shutterBefore = null;
		shutterAfter = null;
		photoDir = null;

		PhotoFiles.saveAsync(before, after, still);
	}

	private static void clearHistory() {
		while (!history.isEmpty()) {
			history.removeFirst().close();
		}

		historyBytes = 0;
	}

	private static void discardAll() {
		clearHistory();

		if (shutterBefore != null) {
			shutterBefore.forEach(NativeImage::close);
			shutterBefore = null;
		}

		if (shutterAfter != null) {
			shutterAfter.forEach(NativeImage::close);
			shutterAfter = null;
		}

		if (pipe != null) {
			pipe.finish();
			pipe = null;
			photoDir = null;
		}

		closeQuietly(stillImage);
		stillImage = null;

		afterTicksLeft = -1;
	}

	private static boolean hudHiddenByUs;

	/** 第一次拿到相机的提示发过没有（null = 还没读过标记文件） */
	private static Boolean hintShown;

	/**
	 * 按设置决定要不要把 HUD 藏起来。
	 * 用的就是原版 F1 那个开关（Hud.toggle），所以和我们之外的逻辑不冲突：
	 * 只在我们真的藏起来过的时候才还原。
	 */
	public static void updateHud(Minecraft client) {
		if (client.player == null) {
			restoreHud(client);
			return;
		}

		if (!SETTINGS.hideUi) {
			restoreHud(client);
			return;
		}

		boolean recording = afterTicksLeft >= 0;
		boolean holding = client.player.getMainHandItem().getItem() == ModItems.CAMERA;

		if (!recording && !holding) {
			restoreHud(client);
			return;
		}

		if (!HudCompat.isHidden(client)) {
			HudCompat.toggle(client);
			hudHiddenByUs = true;
			LivePhotoMod.LOGGER.info("拍照：已隐藏 HUD（设置里开了「拍照时隐藏 UI」）");
		}
	}

	private static void restoreHud(Minecraft client) {
		if (!hudHiddenByUs) {
			return;
		}

		if (HudCompat.isHidden(client)) {
			HudCompat.toggle(client);
			LivePhotoMod.LOGGER.info("拍照：已恢复 HUD");
		}

		hudHiddenByUs = false;
	}
}
