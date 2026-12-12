package com.livephoto.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 26.3 的屏幕绘制入口：{@code extractRenderState(GuiGraphicsExtractor, int mouseX, int mouseY, float partialTick)}。
 *
 * 26.4 简化成了 {@code (GuiGraphicsExtractor)}，所以用这一层基类把差异挡掉。
 */
public abstract class PhotoSettingsScreen extends Screen {
	protected PhotoSettingsScreen(Component title) {
		super(title);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		draw(graphics);
	}

	/** 各版本签名不同，这里只画自己的东西 */
	protected abstract void draw(GuiGraphicsExtractor graphics);
}
