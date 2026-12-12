package com.livephoto.compat;

import java.util.function.Consumer;

import com.livephoto.LivePhotoMod;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Screenshot;

/**
 * 抓帧器（26.1 版）。
 *
 * 这个版本的 GPU API 还没抽成 renderpearl 那一套（没有成熟的 copyTextureToBuffer / buffer.map 用法），
 * 所以退回原版 Screenshot 整屏读回，再自己缩到目标尺寸。
 * 代价是 26.1 上抓帧比 26.4 贵一些，但功能一致。
 */
public final class Capture {
	private static boolean pending;
	private static long requestedAt;
	private static long lastSampleNanos;

	private Capture() {
	}

	public static long lastSampleNanos() {
		return lastSampleNanos;
	}

	public static boolean grab(RenderTarget target, int outWidth, int outHeight, Consumer<NativeImage> sink) {
		if (pending) {
			if (System.currentTimeMillis() - requestedAt < 2000L) {
				return false;
			}

			pending = false;
		}

		pending = true;
		requestedAt = System.currentTimeMillis();

		try {
			Screenshot.takeScreenshot(target, 1, big -> {
				try {
					long started = System.nanoTime();
					NativeImage scaled = scale(big, outWidth, outHeight);
					lastSampleNanos = System.nanoTime() - started;

					if (scaled != big) {
						big.close();
					}

					sink.accept(scaled);
				} catch (Throwable t) {
					LivePhotoMod.LOGGER.warn("采样抓帧失败，这一帧跳过", t);
				} finally {
					pending = false;
				}
			});
		} catch (Throwable t) {
			pending = false;
			LivePhotoMod.LOGGER.warn("抓帧失败，这一帧跳过", t);
			return false;
		}

		return true;
	}

	private static NativeImage scale(NativeImage src, int width, int height) {
		if (src.getWidth() == width && src.getHeight() == height) {
			return src;
		}

		NativeImage dst = new NativeImage(width, height, false);
		int srcW = src.getWidth();
		int srcH = src.getHeight();

		for (int y = 0; y < height; y++) {
			int sy = Math.min(srcH - 1, (int) ((long) y * srcH / height));

			for (int x = 0; x < width; x++) {
				int sx = Math.min(srcW - 1, (int) ((long) x * srcW / width));
				dst.setPixel(x, y, src.getPixel(sx, sy));
			}
		}

		return dst;
	}
}
