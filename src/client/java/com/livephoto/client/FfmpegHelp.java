package com.livephoto.client;

import java.net.URI;
import java.nio.file.Path;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/**
 * 给玩家的 ffmpeg 提示。
 *
 * 之前找不到 ffmpeg 只写一行日志，玩家看到"没有 live.jpg"完全不知道原因。
 * 这里把话说清楚，并给一个可点的下载链接 / 最省事的安装命令。
 */
public final class FfmpegHelp {
	private static final String DOWNLOAD_URL = "https://ffmpeg.org/download.html";

	private FfmpegHelp() {
	}

	/** 聊天栏报"没找到"，附可点的下载链接 */
	public static void notifyMissing(Minecraft client) {
		if (client.player == null) {
			return;
		}

		Component link = Component.literal("[点这里看怎么装]").withStyle(Style.EMPTY
				.withClickEvent(new ClickEvent.OpenUrl(URI.create(DOWNLOAD_URL)))
				.withUnderlined(true)
				.withColor(ChatFormatting.AQUA));

		client.player.sendSystemMessage(Component.empty()
				.append(Component.literal("[Live Photo] ").withStyle(ChatFormatting.GOLD))
				.append(Component.literal("没找到 ffmpeg，这次只存了静帧（手机里看到的是不动的）。")
						.withStyle(ChatFormatting.GRAY))
				.append(link));

		client.player.sendSystemMessage(Component.literal("  最省事：命令行执行  ")
				.withStyle(ChatFormatting.GRAY)
				.append(Component.literal("winget install Gyan.FFmpeg").withStyle(ChatFormatting.WHITE))
				.append(Component.literal("  ，然后重开游戏；也可以把 ffmpeg.exe 的路径写进 config/livephoto-ffmpeg.txt")
						.withStyle(ChatFormatting.GRAY)));
	}

	/** 设置界面点"ffmpeg 状态"时调用：找到了就说在哪，没找到就发安装提示 */
	public static void showStatus(Minecraft client) {
		if (client.player == null) {
			return;
		}

		Path ffmpeg = MotionPhotoExporter.findFfmpeg();

		if (ffmpeg == null) {
			notifyMissing(client);
			return;
		}

		client.player.sendSystemMessage(Component.empty()
				.append(Component.literal("[Live Photo] ").withStyle(ChatFormatting.GOLD))
				.append(Component.literal("ffmpeg 已找到：").withStyle(ChatFormatting.GRAY))
				.append(Component.literal(ffmpeg.toString()).withStyle(ChatFormatting.WHITE)));
	}
}
