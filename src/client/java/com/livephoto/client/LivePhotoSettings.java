package com.livephoto.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

import com.livephoto.LivePhotoMod;

import net.minecraft.client.Minecraft;

/**
 * 拍照参数，从 config/livephoto.properties 读；文件不存在就用默认值。
 *
 * 两套尺寸，和真实手机的 Live Photo 一样：
 *   stillWidth   —— 静帧（照片本体，相册里看到的就是它）。0 = 显示器原生分辨率。
 *   width/height —— 会动的那一段视频，0 = 屏幕原生分辨率。
 *
 * 时长（设置界面里是一条可以往两边拉的时间轴）：
 *   preRollSeconds —— 快门**之前**留多少秒（0 = 不预录，拿相机时完全不抓帧）
 *   afterSeconds   —— 快门**之后**录多少秒
 */
public final class LivePhotoSettings {
	/** 滑块上限：前后各最多 5 秒 */
	public static final float MAX_ROLL_SECONDS = 5.0F;

	public final int width;
	public final int height;
	public final int fps;
	/** 快门之前留多久（秒），0 = 不预录 */
	public final float preRollSeconds;
	/** 快门之后录多久（秒） */
	public final float afterSeconds;
	public final int stillWidth;
	/** 是否额外把每帧存成 PNG（慢，调试用） */
	public final boolean keepFrames;
	/** 拍照时是否隐藏 UI（等 mixin 做好后生效） */
	public final boolean hideUi;

	private LivePhotoSettings(int width, int height, int fps, float preRollSeconds, float afterSeconds,
			int stillWidth, boolean keepFrames, boolean hideUi) {
		this.width = width;
		this.height = height;
		this.fps = fps;
		this.preRollSeconds = preRollSeconds;
		this.afterSeconds = afterSeconds;
		this.stillWidth = stillWidth;
		this.keepFrames = keepFrames;
		this.hideUi = hideUi;
	}

	public float durationSeconds() {
		return preRollSeconds + afterSeconds;
	}

	public static LivePhotoSettings load() {
		int width = 1280;
		int height = 720;
		int fps = 20;
		float preRoll = 1.0F;
		float after = 2.0F;
		int stillWidth = 0;
		boolean keepFrames = false;
		boolean hideUi = false;

		Path file = Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("livephoto.properties");

		if (Files.isRegularFile(file)) {
			Properties props = new Properties();

			try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				props.load(reader);

				width = intOf(props, "width", width);
				height = intOf(props, "height", height);
				fps = intOf(props, "fps", fps);
				stillWidth = intOf(props, "stillWidth", stillWidth);
				keepFrames = Boolean.parseBoolean(props.getProperty("keepFrames", "false").trim());
				hideUi = Boolean.parseBoolean(props.getProperty("hideUi", "false").trim());

				if (props.getProperty("preRollSeconds") != null || props.getProperty("afterSeconds") != null) {
					preRoll = floatOf(props, "preRollSeconds", preRoll);
					after = floatOf(props, "afterSeconds", after);
				} else if (props.getProperty("durationSeconds") != null) {
					// 上一版：总长 + 预录开关，前后平分
					int duration = intOf(props, "durationSeconds", 3);
					boolean pre = Boolean.parseBoolean(props.getProperty("preRoll", "true").trim());
					preRoll = pre ? duration / 2.0F : 0.0F;
					after = duration - preRoll;
				} else {
					// 最早那版：historySeconds + afterSeconds
					preRoll = floatOf(props, "historySeconds", preRoll);
					after = floatOf(props, "afterSeconds", after);
				}
			} catch (IOException e) {
				LivePhotoMod.LOGGER.warn("读不了 config/livephoto.properties，用默认参数", e);
			}
		} else {
			writeDefault(file, width, height, fps, preRoll, after, stillWidth);
		}

		width = clamp(width, 0, 3840);
		height = clamp(height, 0, 2160);
		// 视频帧率可以高（60/120 靠重复帧补齐），抓帧本身还是最多 20 次/秒
		fps = clamp(fps, 1, 120);
		stillWidth = clamp(stillWidth, 0, 3840);
		preRoll = clamp(preRoll, 0.0F, MAX_ROLL_SECONDS);
		after = clamp(after, 0.1F, MAX_ROLL_SECONDS);

		String still = stillWidth == 0 ? "显示器原生分辨率" : (stillWidth + " 宽");

		LivePhotoMod.LOGGER.info(
				"拍照参数：视频 {}x{} @ {} fps；时长 {} 秒（前 {} + 后 {}），静帧 {}，存帧图 {}，拍照隐藏 UI {}",
				width == 0 ? "跟屏幕" : width, height == 0 ? "跟屏幕" : height, fps,
				fmt(preRoll + after), fmt(preRoll), fmt(after), still, keepFrames ? "开" : "关",
				hideUi ? "开" : "关");

		return new LivePhotoSettings(width, height, fps, preRoll, after, stillWidth, keepFrames, hideUi);
	}

	private static String fmt(float seconds) {
		return String.format(Locale.ROOT, "%.1f", seconds);
	}

	private static int intOf(Properties props, String key, int fallback) {
		try {
			return Integer.parseInt(props.getProperty(key, Integer.toString(fallback)).trim());
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static float floatOf(Properties props, String key, float fallback) {
		try {
			return Float.parseFloat(props.getProperty(key, Float.toString(fallback)).trim());
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	private static float clamp(float value, float min, float max) {
		return Math.max(min, Math.min(max, value));
	}

	private static void writeDefault(Path file, int width, int height, int fps, float preRoll, float after,
			int stillWidth) {
		String content = """
				# 动态照片的拍照参数，改完重启游戏生效
				#
				# 【静帧】照片本体，相册里看到的那张。0 = 显示器原生分辨率（最清晰）
				stillWidth=%d
				#
				# 【视频】点开照片时播放的那一段。0 = 屏幕原生分辨率（最清晰，也最吃性能）
				#   fps 最高 120（抓帧最多 20 次/秒，其余靠重复帧补齐）
				width=%d
				height=%d
				fps=%d
				#
				# 【时长】快门之前 / 之后各留多少秒（设置界面里是一条可以往两边拉的时间轴）
				#   preRollSeconds=0 就是不预录：拿着相机时完全不抓帧
				preRollSeconds=%.1f
				afterSeconds=%.1f
				#
				# 要不要额外把每帧也存成 PNG（调试/二次加工用，会明显变慢）
				keepFrames=false
				""".formatted(stillWidth, width, height, fps, preRoll, after);

		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, content, StandardCharsets.UTF_8);
		} catch (IOException ignored) {
			// 写不出来就只是没有配置文件
		}
	}
}
