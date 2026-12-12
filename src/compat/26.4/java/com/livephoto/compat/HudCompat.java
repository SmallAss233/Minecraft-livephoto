package com.livephoto.compat;

import net.minecraft.client.Minecraft;

/** HUD 显隐适配：26.2+ 是 Gui.hud 里的 Hud 对象，toggle() 就是 F1 那个开关。 */
public final class HudCompat {
	private HudCompat() {
	}

	public static boolean isHidden(Minecraft client) {
		return client.gui.hud.isHidden();
	}

	public static void toggle(Minecraft client) {
		client.gui.hud.toggle();
	}
}