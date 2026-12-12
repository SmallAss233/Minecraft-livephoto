package com.livephoto.client;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.livephoto.LivePhotoMod;
import com.livephoto.compat.GuiCompat;
import com.mojang.blaze3d.platform.NativeImage;

/**
 * 把帧直接"流"进 ffmpeg 编码成 MP4。
 *
 * 以前是：先存 40 张 PNG，再让 ffmpeg 读这些 PNG 压视频。
 *   坏处是那 40 次 PNG 编码要吃掉后台线程好几秒 CPU，拍完会顿一下。
 *
 * 现在是：ffmpeg 用 rawvideo 从管道收原始像素，边拍边压。
 *   帧从内存直接进编码器，一次编解码都不做。
 *
 * 写入放在单独一个线程：管道写入可能阻塞（ffmpeg 吃不下时），
 * 绝不能在渲染线程上等。
 */
public final class VideoPipe {
	/** 队列里不能放 null（LinkedBlockingQueue 不允许），所以用标志位 + 超时轮询来收尾 */
	private volatile boolean stopping;

	/** 队列最多攒多少字节的原始帧：ffmpeg 跟不上就丢帧，绝不让内存爆炸 */
	private static final long QUEUE_BYTES = 64L * 1024 * 1024;

	/** 队列元素：一帧原始像素 + 它在视频里要重复几次（抓帧 20/秒，60fps 视频就是重复 3 次） */
	private record QueuedFrame(NativeImage image, int copies) {
	}

	private final Process process;
	private final BlockingQueue<QueuedFrame> queue;
	private final Thread writer;
	private final Path mp4;
	private final int width;
	private final int height;
	private final boolean keepFrames;
	private final Path dir;

	private volatile boolean failed;

	/** 丢帧计数 + 日志限流 */
	private int dropped;
	private long lastDropLog;

	private VideoPipe(Process process, Path mp4, Path dir, int width, int height, boolean keepFrames) {
		this.process = process;
		this.mp4 = mp4;
		this.dir = dir;
		this.width = width;
		this.height = height;
		this.keepFrames = keepFrames;

		// 按内存封顶：1920×1080 一帧 8.3 MB，队列最多 7 帧；1280×720 能放 17 帧
		int frameBytes = Math.max(1, width * height * 4);
		int capacity = (int) Math.max(2L, Math.min(240L, QUEUE_BYTES / frameBytes));
		this.queue = new LinkedBlockingQueue<>(capacity);
		this.writer = new Thread(this::drain, "livephoto-pipe");
		this.writer.setDaemon(true);
		this.writer.start();
	}

	/** 启动编码器；找不到 ffmpeg 就返回 null（调用方退回旧的存帧方案） */
	public static VideoPipe start(Path dir, int width, int height, int fps, boolean keepFrames) {
		Path ffmpeg = MotionPhotoExporter.findFfmpeg();

		if (ffmpeg == null) {
			LivePhotoMod.LOGGER.warn("找不到 ffmpeg，这次只存帧，不生成动态照片");
			return null;
		}

		Path mp4 = dir.resolve("_motion.mp4");

		try {
			Files.createDirectories(dir);

			ProcessBuilder builder = new ProcessBuilder(
					ffmpeg.toString(),
					"-y",
					"-loglevel", "error",
					"-f", "rawvideo",
					"-pix_fmt", "rgba",
					"-s", width + "x" + height,
					"-r", Integer.toString(fps),
					"-i", "-",
					"-preset", "veryfast",
					"-c:v", "libx264",
					"-pix_fmt", "yuv420p",
					"-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2",
					"-movflags", "+faststart",
					mp4.toString());

			builder.redirectErrorStream(true);

			Process process = builder.start();

			// ffmpeg 的日志要有人读，否则管道满了会卡住
			Thread logger = new Thread(() -> {
				try (var reader = process.getInputStream()) {
					reader.transferTo(OutputStream.nullOutputStream());
				} catch (IOException ignored) {
					// 进程结束了，正常
				}
			}, "livephoto-ffmpeg-log");
			logger.setDaemon(true);
			logger.start();

			return new VideoPipe(process, mp4, dir, width, height, keepFrames);
		} catch (IOException e) {
			LivePhotoMod.LOGGER.error("启动 ffmpeg 失败，这次只存帧", e);
			return null;
		}
	}

	/** 丢一帧进去。队列满了（ffmpeg 跟不上）就丢掉这一帧，绝不阻塞游戏 */
	public void offer(NativeImage image) {
		offer(image, 1);
	}

	/**
	 * 丢一帧进去，并让它在视频里重复 copies 次。
	 * 抓帧最多 20 次/秒，选 60/120fps 时靠这个补齐（时间轴是对的，动作细腻度还是抓帧那档）。
	 */
	public void offer(NativeImage image, int copies) {
		if (!queue.offer(new QueuedFrame(image, Math.max(1, copies)))) {
			dropped++;
			long now = System.currentTimeMillis();

			// 丢帧可能每秒好几次，日志要限流，别把日志刷爆
			if (now - lastDropLog > 3000L) {
				lastDropLog = now;
				LivePhotoMod.LOGGER.warn("编码跟不上，已丢 {} 帧（视频会稍微卡顿，但游戏不卡）", dropped);
			}

			closeQuietly(image);
		}
	}

	/** 结束编码，等 ffmpeg 收工，返回 MP4 路径 */
	public Path finish() {
		stopping = true;

		try {
			writer.join(15_000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}

		try {
			process.waitFor();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}

		if (failed || !Files.isRegularFile(mp4)) {
			LivePhotoMod.LOGGER.error("视频编码失败，这个文件夹里只有静帧");
			return null;
		}

		return mp4;
	}

	private void drain() {
		try {
			OutputStream out = process.getOutputStream();
			byte[] buffer = new byte[width * height * 4];
			int index = 0;

			while (true) {
				QueuedFrame frame = queue.poll(100, TimeUnit.MILLISECONDS);

				if (frame == null) {
					// 队列空了：如果上面已经说要收工，就真的收工
					if (stopping) {
						break;
					}

					continue;
				}

				try {
					if (keepFrames) {
						frame.image().writeToFile(dir.resolve(String.format("frame_%03d.png", index)));
					}

					fill(frame.image(), buffer);

					// 一个抓到的帧在视频里可能占好几帧（60fps 视频 = 20 次/秒抓帧 × 3）
					for (int i = 0; i < frame.copies(); i++) {
						out.write(buffer);
					}

					out.flush();
				} finally {
					index += frame.copies();
					closeQuietly(frame.image());
				}
			}

			out.close();
		} catch (Exception e) {
			failed = true;
			LivePhotoMod.LOGGER.error("写视频流失败", e);
		}
	}

	/** 把 NativeImage 的像素拷进 byte[]（RGBA 顺序，和 ffmpeg 的 rawvideo 对齐） */
	private static void fill(NativeImage image, byte[] buffer) {
		GuiCompat.fillPixels(image, buffer);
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
}
