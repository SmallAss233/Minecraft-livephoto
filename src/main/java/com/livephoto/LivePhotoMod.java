package com.livephoto;

import com.livephoto.item.ModItems;

import net.fabricmc.api.ModInitializer;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模组的「公共端」入口。
 *
 * 这里写的代码在客户端和服务端都会跑，所以只能放两边都有的东西：
 * 注册物品、方块、配方、网络包……千万别在这里碰渲染。
 * 所有跟「画面」有关的活，都在 LivePhotoClient 里做。
 */
public class LivePhotoMod implements ModInitializer {
	/** 模组 id，必须和 fabric.mod.json 里的 "id" 一致 */
	public static final String MOD_ID = "livephoto";

	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		ModItems.initialize();
		LOGGER.info("Live Photo 公共端初始化完成");
	}

	/** 随手生成本模组的命名空间 id：id("camera") -> livephoto:camera */
	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
