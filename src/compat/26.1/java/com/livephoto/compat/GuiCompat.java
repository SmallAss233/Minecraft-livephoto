package com.livephoto.compat;

import java.nio.ByteBuffer;
import java.nio.file.Path;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** GUI 绘制 / 渲染目标 / 像素读取的版本适配（每个版本一份）。 */
public final class GuiCompat {
	private GuiCompat() {
	}

	public static void blitSprite(GuiGraphicsExtractor graphics, Identifier sprite,
			int x, int y, int width, int height, int color) {
		graphics.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, sprite, x, y, width, height, color);
	}

	/** 用系统文件管理器打开文件夹 */
	public static void openFolder(Path dir) {
		net.minecraft.util.Util.getPlatform().openPath(dir);
	}

	/** 主渲染目标（各版本拿法不同） */
	public static RenderTarget mainRenderTarget(Minecraft client) {
		return client.getMainRenderTarget();
	}

	/** 把 NativeImage 的像素按 RGBA 字节顺序拷进 buffer，返回写入字节数 */
	public static int fillPixels(NativeImage image, byte[] buffer) {
		int[] pixels = image.getPixelsABGR();
		int count = Math.min(pixels.length, buffer.length / 4);

		for (int i = 0; i < count; i++) {
			int pixel = pixels[i];
			int at = i * 4;
			buffer[at] = (byte) (pixel & 0xFF);
			buffer[at + 1] = (byte) ((pixel >> 8) & 0xFF);
			buffer[at + 2] = (byte) ((pixel >> 16) & 0xFF);
			buffer[at + 3] = (byte) ((pixel >> 24) & 0xFF);
		}

		return count * 4;
	}
}