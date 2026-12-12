package com.livephoto.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 26.4 的屏幕绘制入口：{@code extractRenderState(GuiGraphicsExtractor)}。
 *
 * 26.3 的签名是 {@code (GuiGraphicsExtractor, int mouseX, int mouseY, float partialTick)}，
 * 所以用这一层基类把差异挡掉，LivePhotoScreen 只管实现 {@link #draw}。
 */
public abstract class PhotoSettingsScreen extends Screen {
	protected PhotoSettingsScreen(Component title) {
		super(title);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		draw(graphics);
	}

	/** 各版本签名不同，这里只画自己的东西 */
	protected abstract void draw(GuiGraphicsExtractor graphics);
}
