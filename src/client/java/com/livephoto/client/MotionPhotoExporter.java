package com.livephoto.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.livephoto.LivePhotoMod;

/**
 * 把拍好的帧导出成手机相册认的「动态照片」（Motion Photo）。
 *
 * Motion Photo 本质上就是三个东西粘在一起：
 *     [一张普通 JPEG] + [一段 MP4] + [XMP 元数据]
 * 相册读到 XMP 里的 GCamera:MotionPhoto 标记，就知道"这张照片后面跟着段视频"，
 * 点开时会播放它。Google 相册和大部分安卓相册都支持。
 *
 * 视频编码和封面转码都交给 ffmpeg（Minecraft 自带的裁剪版 JRE 里没有 JPEG 编码器，
 * 更没有 H.264 编码器）。找不到 ffmpeg 就跳过这一步，帧本身仍然完好保存在同一个文件夹里。
 */
public final class MotionPhotoExporter {
	/** 上次检查的结果缓存（设置界面每帧都会问一次，别每次都去翻磁盘） */
	private static Boolean cachedAvailable;
	private static long cachedAt;

	/** 找 ffmpeg：环境变量 > 配置文件 > PATH > winget/scoop/choco 常见位置 */
	static Path findFfmpeg() {
		String fromEnv = System.getenv("LIVEPHOTO_FFMPEG");

		if (fromEnv != null && !fromEnv.isBlank()) {
			Path p = Path.of(fromEnv);

			if (Files.isRegularFile(p)) {
				return p;
			}
		}

		Path config = net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath()
				.resolve("config").resolve("livephoto-ffmpeg.txt");

		if (Files.isRegularFile(config)) {
			try {
				String line = Files.readString(config, StandardCharsets.UTF_8).trim();

				if (!line.isEmpty() && Files.isRegularFile(Path.of(line))) {
					return Path.of(line);
				}
			} catch (IOException ignored) {
				// 配置读不出来就当没配
			}
		}

		String pathEnv = System.getenv("PATH");

		if (pathEnv != null) {
			for (String entry : pathEnv.split(";")) {
				Path candidate = Path.of(entry, "ffmpeg.exe");

				if (Files.isRegularFile(candidate)) {
					return candidate;
				}
			}
		}

		// 包管理器装完一般不会自动进 PATH（要重开终端），所以直接翻它们的默认位置
		String localAppData = System.getenv("LOCALAPPDATA");
		String userProfile = System.getenv("USERPROFILE");
		String programData = System.getenv("ProgramData");

		List<Path> guesses = new ArrayList<>();

		if (localAppData != null) {
			guesses.add(Path.of(localAppData, "Microsoft", "WinGet", "Links", "ffmpeg.exe"));
		}

		if (userProfile != null) {
			guesses.add(Path.of(userProfile, "scoop", "shims", "ffmpeg.exe"));
		}

		if (programData != null) {
			guesses.add(Path.of(programData, "chocolatey", "bin", "ffmpeg.exe"));
		}

		for (String guess : new String[] {
				"D:\\FFJPG\\ffmpeg-master-latest-win64-gpl\\bin\\ffmpeg.exe",
				"C:\\ffmpeg\\bin\\ffmpeg.exe",
				"D:\\ffmpeg\\bin\\ffmpeg.exe"
		}) {
			guesses.add(Path.of(guess));
		}

		for (Path guess : guesses) {
			if (Files.isRegularFile(guess)) {
				return guess;
			}
		}

		return null;
	}

	/** ffmpeg 到底找没找到（结果缓存 5 秒，装完不用重启游戏也能刷出来） */
	public static boolean available() {
		long now = System.currentTimeMillis();

		if (cachedAvailable == null || now - cachedAt > 5000L) {
			cachedAvailable = findFfmpeg() != null;
			cachedAt = now;
		}

		return cachedAvailable;
	}

	/** 把缓存清掉（比如用户刚把 ffmpeg 路径写进配置） */
	public static void invalidate() {
		cachedAvailable = null;
	}


	/** 在后台线程里导出，不挡游戏 */
	public static void exportAsync(Path photoDir, int fps, int shutterFrame) {
		Thread thread = new Thread(() -> export(photoDir, fps, shutterFrame), "livephoto-export");
		thread.setDaemon(true);
		thread.start();
	}

	private static void export(Path photoDir, int fps, int shutterFrame) {
		Path ffmpeg = findFfmpeg();

		if (ffmpeg == null) {
			LivePhotoMod.LOGGER.warn("找不到 ffmpeg，跳过动态照片导出（帧还在 {}）", photoDir);
			invalidate();

			// 静默失败最坑人：这里直接在聊天栏告诉玩家
			net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
			client.execute(() -> FfmpegHelp.notifyMissing(client));
			return;
		}

		long started = System.currentTimeMillis();
		Path mp4 = photoDir.resolve("_motion.mp4");
		Path out = photoDir.resolve("live.jpg");

		try {
			// 边拍边编码时 MP4 早就生成好了，这一步只是把封面和 XMP 拼上去
			if (!Files.isRegularFile(mp4)) {
				encodeMp4(ffmpeg, photoDir, fps, mp4);
			}

			byte[] mp4Bytes = Files.readAllBytes(mp4);
			byte[] jpeg = coverJpeg(ffmpeg, photoDir, shutterFrame);
			byte[] jpegWithXmp = injectXmp(jpeg, buildXmp(jpeg.length, mp4Bytes.length));

			byte[] result = new byte[jpegWithXmp.length + mp4Bytes.length];
			System.arraycopy(jpegWithXmp, 0, result, 0, jpegWithXmp.length);
			System.arraycopy(mp4Bytes, 0, result, jpegWithXmp.length, mp4Bytes.length);

			Files.write(out, result);

			LivePhotoMod.LOGGER.info("动态照片已导出：{}（{} KB，耗时 {} ms）",
					out, result.length / 1024, System.currentTimeMillis() - started);
		} catch (Exception e) {
			LivePhotoMod.LOGGER.error("导出动态照片失败", e);
		} finally {
			// 顺手把普通 MP4 留下来：iPhone 不认 Motion Photo，
			// 但任何设备都能直接播 MP4 —— 这是最稳的"给谁都能看"的产物
			try {
				if (Files.isRegularFile(mp4)) {
					Path video = photoDir.resolve("live.mp4");
					Files.deleteIfExists(video);
					Files.move(mp4, video, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (IOException e) {
				LivePhotoMod.LOGGER.warn("保留 live.mp4 失败（不影响 live.jpg）", e);
			}
		}
	}

	/** 调 ffmpeg 把 PNG 序列压成 H.264 MP4 */
	private static void encodeMp4(Path ffmpeg, Path photoDir, int fps, Path out)
			throws IOException, InterruptedException {
		List<String> command = new ArrayList<>();
		command.add(ffmpeg.toString());
		command.add("-y");
		command.add("-loglevel");
		command.add("error");
		command.add("-framerate");
		command.add(Integer.toString(fps));
		command.add("-i");
		command.add(photoDir.resolve("frame_%03d.png").toString());
		command.add("-c:v");
		command.add("libx264");
		command.add("-pix_fmt");
		command.add("yuv420p");
		command.add("-vf");
		command.add("scale=trunc(iw/2)*2:trunc(ih/2)*2");
		command.add("-movflags");
		command.add("+faststart");
		command.add(out.toString());

		runFfmpeg(command, out, "ffmpeg 压视频失败");
	}

	/**
	 * 封面 = 快门那一帧，转成 JPEG。
	 *
	 * 不用 javax.imageio：Minecraft 自带的裁剪版 JRE 里 JPEG 编码器被砍掉了，
	 * ImageIO.write 会直接返回 false。反正 ffmpeg 已经在手边，让它顺手转一张。
	 */
	private static byte[] coverJpeg(Path ffmpeg, Path photoDir, int shutterFrame)
			throws IOException, InterruptedException {
		// 有全分辨率静帧就用它当封面：相册里看到的就是这张，越清越好
		Path frame = photoDir.resolve("still.png");

		if (!Files.isRegularFile(frame)) {
			frame = photoDir.resolve(String.format("frame_%03d.png", shutterFrame));
		}

		if (!Files.isRegularFile(frame)) {
			throw new IOException("找不到封面帧：" + frame);
		}

		Path out = photoDir.resolve("_cover.jpg");

		List<String> command = new ArrayList<>();
		command.add(ffmpeg.toString());
		command.add("-y");
		command.add("-loglevel");
		command.add("error");
		command.add("-i");
		command.add(frame.toString());
		command.add("-q:v");
		command.add("2");
		command.add("-frames:v");
		command.add("1");
		command.add(out.toString());

		try {
			runFfmpeg(command, out, "ffmpeg 转封面失败");
			return Files.readAllBytes(out);
		} finally {
			try {
				Files.deleteIfExists(out);
			} catch (IOException ignored) {
				// 临时文件删不掉无所谓
			}
		}
	}

	/** 跑一次 ffmpeg，非 0 退出码就抛异常，把它的输出带出来方便排查 */
	private static void runFfmpeg(List<String> command, Path expectedOutput, String what)
			throws IOException, InterruptedException {
		ProcessBuilder builder = new ProcessBuilder(command);
		builder.redirectErrorStream(true);

		Process process = builder.start();
		StringBuilder log = new StringBuilder();

		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
			String line;

			while ((line = reader.readLine()) != null) {
				log.append(line).append('\n');
			}
		}

		int exit = process.waitFor();

		if (exit != 0 || !Files.isRegularFile(expectedOutput)) {
			throw new IOException(what + "（退出码 " + exit + "）：" + log);
		}
	}

	private static byte[] buildXmp(int jpegLength, int mp4Length) {
		String xmp = """
				<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.0-jc003">
				 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
				  <rdf:Description rdf:about=""
				    xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
				    xmlns:Container="http://ns.google.com/photos/1.0/container/"
				    xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
				    GCamera:MotionPhoto="1"
				    GCamera:MotionPhotoVersion="1"
				    GCamera:MotionPhotoPresentationTimestampUs="0"
				    GCamera:MicroVideo="1"
				    GCamera:MicroVideoVersion="1"
				    GCamera:MicroVideoOffset="%d"
				    GCamera:MicroVideoPresentationTimestampUs="0">
				   <Container:Directory>
				    <rdf:Seq>
				     <rdf:li rdf:parseType="Resource">
				      <Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="%d" Item:Padding="0"/>
				     </rdf:li>
				     <rdf:li rdf:parseType="Resource">
				      <Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="%d" Item:Padding="0"/>
				     </rdf:li>
				    </rdf:Seq>
				   </Container:Directory>
				  </rdf:Description>
				 </rdf:RDF>
				</x:xmpmeta>""".formatted(mp4Length, jpegLength, mp4Length);

		return xmp.getBytes(StandardCharsets.UTF_8);
	}

	/** 把 XMP 作为 APP1 段塞到 JPEG 的 SOI 后面 */
	private static byte[] injectXmp(byte[] jpeg, byte[] xmp) throws IOException {
		if (jpeg.length < 2 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) {
			throw new IOException("封面不是合法 JPEG");
		}

		byte[] header = "http://ns.adobe.com/xap/1.0/\u0000".getBytes(StandardCharsets.US_ASCII);
		int payloadLength = header.length + xmp.length;

		if (payloadLength + 2 > 0xFFFF) {
			throw new IOException("XMP 太长，塞不进 APP1 段");
		}

		byte[] result = new byte[jpeg.length + 4 + payloadLength];
		int cursor = 0;

		result[cursor++] = (byte) 0xFF;
		result[cursor++] = (byte) 0xD8;

		result[cursor++] = (byte) 0xFF;
		result[cursor++] = (byte) 0xE1;
		result[cursor++] = (byte) ((payloadLength + 2) >> 8);
		result[cursor++] = (byte) ((payloadLength + 2) & 0xFF);

		System.arraycopy(header, 0, result, cursor, header.length);
		cursor += header.length;
		System.arraycopy(xmp, 0, result, cursor, xmp.length);
		cursor += xmp.length;

		System.arraycopy(jpeg, 2, result, cursor, jpeg.length - 2);

		return result;
	}

	private MotionPhotoExporter() {
	}
}
