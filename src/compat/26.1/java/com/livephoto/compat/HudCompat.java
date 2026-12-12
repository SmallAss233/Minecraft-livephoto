package com.livephoto.compat;

import net.minecraft.client.Minecraft;

/**
 * HUD 显隐适配（26.1）：这个版本还没有独立的 Hud 类，
 * F1 对应的就是 Options.hideGui 这个开关。
 */
public final class HudCompat {
	private HudCompat() {
	}

	public static boolean isHidden(Minecraft client) {
		return client.options.hideGui;
	}

	public static void toggle(Minecraft client) {
		client.options.hideGui = !client.options.hideGui;
	}
}