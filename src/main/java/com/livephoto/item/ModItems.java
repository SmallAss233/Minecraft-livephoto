package com.livephoto.item;

import java.util.function.Function;

import com.livephoto.LivePhotoMod;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;

/**
 * 所有物品在这里注册。
 *
 * 注册物品只需要三步：
 *   1. 造一个 ResourceKey（相当于物品的"身份证号"：livephoto:camera）
 *   2. 造出 Item 实例，并把身份证号塞进它的 Properties
 *   3. 丢进游戏的物品注册表 BuiltInRegistries.ITEM
 */
public final class ModItems {
	public static final ResourceKey<Item> CAMERA_KEY = ResourceKey.create(Registries.ITEM, LivePhotoMod.id("camera"));
	public static final Item CAMERA = register(CAMERA_KEY, CameraItem::new, new Item.Properties().stacksTo(1));

	/**
	 * 原版"工具与实用物品"那一页的注册表 key。
	 *
	 * 26.4 里 CreativeModeTabs 的字段是 private 的，所以按注册名自己拼一个。
	 */
	private static final ResourceKey<CreativeModeTab> TOOLS_TAB = ResourceKey.create(
			Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("tools_and_utilities"));

	/**
	 * 通用的注册小工具。
	 *
	 * @param key      物品的身份证号
	 * @param factory  怎么造这个物品（一般是 XxxItem::new）
	 * @param settings 物品属性（堆叠数、稀有度、数据组件……）
	 */
	public static Item register(ResourceKey<Item> key, Function<Item.Properties, Item> factory, Item.Properties settings) {
		Item item = factory.apply(settings.setId(key));
		Registry.register(BuiltInRegistries.ITEM, key, item);
		return item;
	}

	/**
	 * 在模组初始化时调用：把相机放进创造模式物品栏。
	 *
	 * 这一步同时也是 JEI 能找到它的前提 —— JEI 的物品列表就是照着创造模式分页建的，
	 * 不在任何分页里的物品搜不到。
	 */
	public static void initialize() {
		CreativeModeTabEvents.modifyOutputEvent(TOOLS_TAB).register(output -> output.accept(CAMERA));
	}

	private ModItems() {
	}
}
