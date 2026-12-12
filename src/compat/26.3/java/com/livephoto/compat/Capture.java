package com.livephoto.compat;

import java.nio.ByteBuffer;
import java.util.function.Consumer;

import com.livephoto.LivePhotoMod;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;

/**
 * 抓帧器（26.3 版）：拷贝到 GpuBuffer，26.3 的 copyTextureToBuffer 自带完成回调，在回调里采样。
 *
 * 为什么不用 Screenshot.takeScreenshot？
 *   它要求屏幕宽高都能被 downscale 整除；渲染目标经常是奇数（实测 2560×1377），
 *   一个倍数都选不上，只能全分辨率读回（每帧 13.4 MB），20 次/秒直接把渲染线程吃掉。
 *
 * 这套做法（各版本都一样，只有"拷贝完成回调"的形式不同）：
 *   1. 复用一块 GpuBuffer，不再每帧分配 13 MB；
 *   2. 拷完在回调里按**目标尺寸**采样，目标多大就只读多少像素；
 *   3. 逐行倒着写（GPU 纹理上下颠倒，和原版 Screenshot 一致）。
 */
public final class Capture {
	private static GpuBuffer buffer;
	private static int bufferWidth;
	private static int bufferHeight;
	private static int bufferBytesPerPixel;

	/** 上一次抓帧还没回来（同一时刻只允许一次读回） */
	private static boolean pending;
	private static long requestedAt;

	/** 上一次采样花了多久（纳秒），只用于日志诊断 */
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

		GpuTexture color = target.getColorTexture();

		if (color == null) {
			return false;
		}

		int width = target.width;
		int height = target.height;

		if (width <= 0 || height <= 0) {
			return false;
		}

		int bytesPerPixel = Math.max(1, color.getFormat().blockSize());
		GpuBuffer gpuBuffer = buffer(width, height, bytesPerPixel);

		if (gpuBuffer == null) {
			return false;
		}

		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();

		pending = true;
		requestedAt = System.currentTimeMillis();

		// 26.3 的签名多一个完成回调（Runnable），拷贝完在回调里采样，不需要 queueFencedTask
		encoder.copyTextureToBuffer(color, gpuBuffer, 0L,
				() -> finish(gpuBuffer, width, height, bytesPerPixel, outWidth, outHeight, sink), 0);

		return true;
	}

	private static void finish(GpuBuffer gpuBuffer, int width, int height, int bytesPerPixel,
			int outWidth, int outHeight, Consumer<NativeImage> sink) {
		try {
			long started = System.nanoTime();
			NativeImage image = sample(gpuBuffer, width, height, bytesPerPixel, outWidth, outHeight);
			lastSampleNanos = System.nanoTime() - started;

			sink.accept(image);
		} catch (Throwable t) {
			LivePhotoMod.LOGGER.warn("采样抓帧失败，这一帧跳过", t);
		} finally {
			pending = false;
		}
	}

	/** 屏幕尺寸变了才重建（复用是这套方案省一半开销的关键） */
	private static GpuBuffer buffer(int width, int height, int bytesPerPixel) {
		if (buffer != null && !buffer.isClosed()
				&& bufferWidth == width && bufferHeight == height && bufferBytesPerPixel == bytesPerPixel) {
			return buffer;
		}

		closeBuffer();

		try {
			long bytes = (long) width * height * bytesPerPixel;
			buffer = RenderSystem.getDevice().createBuffer(() -> "livephoto-capture",
					GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, bytes);
			bufferWidth = width;
			bufferHeight = height;
			bufferBytesPerPixel = bytesPerPixel;
			return buffer;
		} catch (Throwable t) {
			LivePhotoMod.LOGGER.warn("分配抓帧缓冲失败", t);
			buffer = null;
			return null;
		}
	}

	private static NativeImage sample(GpuBuffer source, int srcWidth, int srcHeight, int bytesPerPixel,
			int outWidth, int outHeight) {
		NativeImage image = new NativeImage(outWidth, outHeight, false);

		// 列映射预先算好：省掉每个像素的除法
		int[] columnMap = new int[outWidth];

		for (int x = 0; x < outWidth; x++) {
			columnMap[x] = (int) ((long) x * srcWidth / outWidth);
		}

		try {
			try (GpuBufferSlice.MappedView view = source.map(true, false)) {
				ByteBuffer data = view.data();
				ByteBuffer out = image.getPixelBytes();

				for (int y = 0; y < outHeight; y++) {
					int srcY = (int) ((long) y * srcHeight / outHeight);
					int srcRow = srcY * srcWidth;
					int dstRow = outHeight - 1 - y;   // 缓冲区是上下颠倒的
					int dstBase = dstRow * outWidth * 4;

					for (int x = 0; x < outWidth; x++) {
						int pixel = data.getInt((srcRow + columnMap[x]) * bytesPerPixel);
						out.putInt(dstBase + x * 4, pixel | 0xFF000000);
					}
				}
			}

			return image;
		} catch (Throwable t) {
			image.close();
			throw t;
		}
	}

	private static void closeBuffer() {
		if (buffer != null) {
			try {
				buffer.close();
			} catch (Throwable ignored) {
				// 关不掉就算了
			}

			buffer = null;
		}
	}
}
