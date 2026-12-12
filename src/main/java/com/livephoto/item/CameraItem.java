package com.livephoto.item;

import com.livephoto.ClientHooks;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/**
 * 照相机。
 *
 * 右键触发一次快门。真正的拍照动作在客户端做（见 PhotoStudio），
 * 这里只负责"什么时候拍"。
 */
public class CameraItem extends Item {
	public CameraItem(Properties properties) {
		super(properties);
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		// 蹲下右键 = 打开设置界面（不拍照）
		if (level.isClientSide() && player.isShiftKeyDown()) {
			ClientHooks.settings.run();
			return InteractionResult.SUCCESS;
		}

		// 只有客户端才需要拍照；服务端这边什么都不做，避免重复触发
		if (level.isClientSide()) {
			ClientHooks.shutter.shoot();
		}

		return InteractionResult.SUCCESS;
	}
}
