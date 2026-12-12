package com.livephoto.client;

import com.livephoto.ClientHooks;
import com.livephoto.LivePhotoMod;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * 模组的「客户端」入口。
 *
 * 拍照、读帧、导出——这些只在玩家电脑上发生的事，全写在这边。
 * 服务端根本不会加载这个类。
 */
@Environment(EnvType.CLIENT)
public class LivePhotoClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		// 按快门 = 开始录这一段动态照片
		ClientHooks.shutter = FrameRecorder::shutter;
		ClientHooks.settings = () -> net.minecraft.client.Minecraft.getInstance()
				.setScreenAndShow(new LivePhotoScreen());

		// 每个客户端 tick 都让卷片器转一下（它自己判断要不要抓帧）
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			FrameRecorder.tick(client);
			FrameRecorder.updateHud(client);
		});

		LivePhotoMod.LOGGER.info("Live Photo 客户端初始化完成（蹲下右键相机打开设置）");
	}
}
