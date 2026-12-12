package com.livephoto.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.livephoto.LivePhotoMod;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;

/**
 * 把拍好的东西落盘。
 *
 * 主路径（有 ffmpeg）：视频已经在拍摄过程中流式编码好了，这里只负责
 * 把静帧写成 still.png、写个 meta.json，再让导出器把封面 + MP4 粘成 live.jpg。
 *
 * 备用路径（没 ffmpeg）：把帧一张张写成 PNG，不生成 live.jpg。
 */
public final class PhotoFiles {
	private static final ExecutorService SAVER = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "livephoto-saver");
		thread.setDaemon(true);
		return thread;
	});

	private PhotoFiles() {
	}

	/** 流式模式：等编码器收尾 → 写静帧 → 拼装 live.jpg */
	public static void finalizeStreamed(VideoPipe pipe, Path dir, NativeImage still, int fps, int shutterFrame) {
		SAVER.execute(() -> {
			try {
				Path mp4 = pipe.finish();

				if (still != null) {
					still.writeToFile(dir.resolve("still.png"));
				}

				writeMeta(dir, mp4 != null ? -1 : 0, fps, shutterFrame, still != null);

				if (mp4 != null) {
					MotionPhotoExporter.exportAsync(dir, fps, shutterFrame);
				}

				LivePhotoMod.LOGGER.info("照片已保存：{}", dir);
			} catch (IOException e) {
				LivePhotoMod.LOGGER.error("保存照片失败", e);
			} finally {
				if (still != null) {
					still.close();
				}
			}
		});
	}

	/** 备用模式：一帧一帧写 PNG（没有 ffmpeg 时用） */
	public static void saveAsync(List<NativeImage> before, List<NativeImage> after, NativeImage still) {
		SAVER.execute(() -> save(before, after, still));
	}

	private static void save(List<NativeImage> before, List<NativeImage> after, NativeImage still) {
		Path root = Minecraft.getInstance().gameDirectory.toPath().resolve("livephoto");
		Path dir = root.resolve("photo-" + System.currentTimeMillis());

		try {
			Files.createDirectories(dir);

			if (still != null) {
				still.writeToFile(dir.resolve("still.png"));
			}

			int index = 0;

			for (NativeImage frame : before) {
				frame.writeToFile(dir.resolve(frameName(index++)));
			}

			for (NativeImage frame : after) {
				frame.writeToFile(dir.resolve(frameName(index++)));
			}

			// 备用模式的帧是"每抓一次一张"，帧率要用抓帧频率（不是视频帧率——
			// 60fps 视频靠重复帧，PNG 序列里没有重复帧）
			int fps = FrameRecorder.CAPTURE_FPS;
			writeMeta(dir, index, fps, before.size(), still != null);

			LivePhotoMod.LOGGER.info("动态照片已存帧：{}（{} 帧，快门在第 {} 帧）", dir, index, before.size());
		} catch (IOException e) {
			LivePhotoMod.LOGGER.error("保存动态照片失败", e);
		} finally {
			for (NativeImage frame : before) {
				frame.close();
			}

			for (NativeImage frame : after) {
				frame.close();
			}

			if (still != null) {
				still.close();
			}
		}
	}

	/** frames = -1 表示帧在视频里，没有单独的 PNG */
	private static void writeMeta(Path dir, int frames, int fps, int shutterFrame, boolean hasStill) throws IOException {
		String meta = String.format(Locale.ROOT,
				"{\"frames\":%d,\"fps\":%d,\"width\":%d,\"height\":%d,\"shutterFrame\":%d,\"still\":%s}",
				frames, fps, FrameRecorder.FRAME_W, FrameRecorder.FRAME_H, shutterFrame, hasStill);

		Files.writeString(dir.resolve("meta.json"), meta);
	}

	private static String frameName(int index) {
		return String.format(Locale.ROOT, "frame_%03d.png", index);
	}
}
