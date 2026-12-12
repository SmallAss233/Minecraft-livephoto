package com.livephoto.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.livephoto.compat.GuiCompat;
import net.minecraft.client.gui.components.Button;
import com.livephoto.compat.PhotoSettingsScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 拍照设置界面（蹲下右键相机打开）。
 *
 * 时长不是几个固定档位，而是一条**时间轴滑块**，外观照抄原版滑块
 * （`widget/slider` + `widget/slider_handle` 那两张贴图）：
 *   中间黄线 = 按下快门的那一刻
 *   左右两根白色把手 = "快门之前留多久" / "之后录多久"，用鼠标往两边拖
 *   左边拖到最左 = 不预录（拿着相机时完全不抓帧）
 *
 * 26.4 的界面是新架构：绘制在 extractRenderState(GuiGraphicsExtractor) 里做，
 * 鼠标事件直接写在 Screen 上（比自定义控件省事，也不用管拖拽分发）。
 */
public class LivePhotoScreen extends PhotoSettingsScreen {
	private static final int[][] RESOLUTIONS = { { 960, 540 }, { 1280, 720 }, { 1920, 1080 }, { 0, 0 } };
	/** 视频帧率：>20 的部分靠"抓到的帧重复几次"补齐 */
	private static final int[] FPS_OPTIONS = { 5, 10, 20, 30, 60, 120 };
	private static final int[] STILL_WIDTHS = { 0, 1920, 1280 };

	private static final float MAX_ROLL = LivePhotoSettings.MAX_ROLL_SECONDS;

	/** 行距下限：按钮高 20，再紧就贴在一起了 */
	private static final int STEP_MIN = 22;

	/** 原版滑块用的贴图 */
	private static final Identifier SLIDER_SPRITE = Identifier.withDefaultNamespace("widget/slider");
	private static final Identifier SLIDER_HANDLE_SPRITE = Identifier.withDefaultNamespace("widget/slider_handle");
	private static final Identifier SLIDER_HANDLE_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/slider_handle_highlighted");

	private int resolutionIndex;
	private int fpsIndex;
	private int stillIndex;
	private boolean hideUi;

	/** 快门之前 / 之后的秒数 */
	private float beforeSeconds = 1.0F;
	private float afterSeconds = 2.0F;

	private int sliderX;
	private int sliderY;
	private int sliderWidth;
	private int sliderHeight;

	/** 正在拖哪根：-1 = 左（之前），1 = 右（之后），0 = 没在拖 */
	private int dragging;

	public LivePhotoScreen() {
		super(Component.literal("动态照片 · 拍照设置"));
	}

	@Override
	protected void init() {
		LivePhotoSettings current = LivePhotoSettings.load();

		resolutionIndex = nearestResolution(current.width, current.height);
		fpsIndex = nearestIndex(FPS_OPTIONS, current.fps);
		stillIndex = nearestIndex(STILL_WIDTHS, current.stillWidth);
		hideUi = current.hideUi;
		beforeSeconds = current.preRollSeconds;
		afterSeconds = current.afterSeconds;

		int left = this.width / 2 - 100;

		// 一共 8 行（7 个按钮 + 1 条时间轴），整块垂直居中；
		// 屏幕矮（GUI 缩放很大）的时候自动压缩行距，保证"完成"不会被挤到屏幕外
		int rows = 7;
		int step = 26;
		int total = rows * step + 20;
		int top = (this.height - total) / 2;

		while (top < 8 && step > STEP_MIN) {
			step -= 2;
			total = rows * step + 20;
			top = (this.height - total) / 2;
		}

		top = Math.max(8, top);

		sliderX = left;
		sliderY = top + step * 2;
		sliderWidth = 200;
		sliderHeight = 20;

		// 滑块下面不留说明文字，直接接下一行（间距和其他按钮一致）
		int next = sliderY + step;

		addRenderableWidget(Button.builder(Component.empty(), button -> {
			resolutionIndex = (resolutionIndex + 1) % RESOLUTIONS.length;
			button.setMessage(resolutionText());
		}).bounds(left, top, 200, 20).build()).setMessage(resolutionText());

		addRenderableWidget(Button.builder(Component.empty(), button -> {
			fpsIndex = (fpsIndex + 1) % FPS_OPTIONS.length;
			button.setMessage(fpsText());
		}).bounds(left, top + step, 200, 20).build()).setMessage(fpsText());

		addRenderableWidget(Button.builder(Component.empty(), button -> {
			stillIndex = (stillIndex + 1) % STILL_WIDTHS.length;
			button.setMessage(stillText());
		}).bounds(left, next, 200, 20).build()).setMessage(stillText());

		addRenderableWidget(Button.builder(Component.empty(), button -> {
			hideUi = !hideUi;
			button.setMessage(hideUiText());
		}).bounds(left, next + step, 200, 20).build()).setMessage(hideUiText());

		// 直接用系统的文件管理器打开照片文件夹（Blaze3D.openPath 就是原版开 folder 用的）
		addRenderableWidget(Button.builder(Component.literal("打开照片文件夹"), button -> openPhotoFolder())
				.bounds(left, next + step * 2, 200, 20).build());

		// ffmpeg 状态：找不到就点开安装说明（很多玩家就是卡在这一步）
		addRenderableWidget(Button.builder(ffmpegText(), button -> showFfmpegStatus())
				.bounds(left, next + step * 3, 200, 20).build());

		addRenderableWidget(Button.builder(Component.literal("完成"), button -> onClose())
				.bounds(left, next + step * 4, 200, 20).build());
	}

	private Component ffmpegText() {
		if (MotionPhotoExporter.available()) {
			return Component.literal("ffmpeg：已找到（可导出动态照片）");
		}

		return Component.literal("ffmpeg：未找到（点这里看怎么装）");
	}

	private void showFfmpegStatus() {
		MotionPhotoExporter.invalidate();

		// 没找到的话把界面关掉，聊天栏里的链接才看得见（onClose 会先存设置）
		if (!MotionPhotoExporter.available()) {
			onClose();
		}

		FfmpegHelp.showStatus(this.minecraft);
	}

	/** 打开 livephoto 文件夹；没有就先建出来 */
	private void openPhotoFolder() {
		Path dir = this.minecraft.gameDirectory.toPath().resolve("livephoto");

		try {
			Files.createDirectories(dir);
		} catch (IOException ignored) {
			// 建不出来就让系统自己报错吧
		}

		GuiCompat.openFolder(dir);
	}

	// ---------- 画时间轴（照原版滑块的样子） ----------

	@Override
	protected void draw(GuiGraphicsExtractor graphics) {
		// 底：原版滑块贴图（整条轨道）
		GuiCompat.blitSprite(graphics, SLIDER_SPRITE,
				sliderX, sliderY, sliderWidth, sliderHeight, 0xFFFFFFFF);

		int center = centerX();
		int leftHandle = leftHandleX();
		int rightHandle = rightHandleX();

		// 快门时刻：一条细黄线
		graphics.fill(center - 1, sliderY + 3, center + 1, sliderY + sliderHeight - 3, 0xFFFFD040);

		// 两根把手（正在拖的那根用高亮贴图）
		GuiCompat.blitSprite(graphics,
				dragging == -1 ? SLIDER_HANDLE_HIGHLIGHTED : SLIDER_HANDLE_SPRITE,
				leftHandle - 4, sliderY, 8, sliderHeight, 0xFFFFFFFF);
		GuiCompat.blitSprite(graphics,
				dragging == 1 ? SLIDER_HANDLE_HIGHLIGHTED : SLIDER_HANDLE_SPRITE,
				rightHandle - 4, sliderY, 8, sliderHeight, 0xFFFFFFFF);

		// 文字画在滑块正中间，和原版一致
		graphics.centeredText(this.font,
				Component.literal("前 " + fmt(beforeSeconds) + " ＋ 后 " + fmt(afterSeconds)
						+ " 秒（共 " + fmt(beforeSeconds + afterSeconds) + " 秒）"),
				center, sliderY + 6, 0xFFFFFFFF);
	}

	// ---------- 拖动 ----------

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}

		if (!overSlider(event.x(), event.y())) {
			return false;
		}

		dragging = Math.abs(event.x() - leftHandleX()) <= Math.abs(event.x() - rightHandleX()) ? -1 : 1;
		applyMouse(event.x());
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (dragging == 0) {
			return super.mouseDragged(event, dragX, dragY);
		}

		applyMouse(event.x());
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging != 0) {
			dragging = 0;
			return true;
		}

		return super.mouseReleased(event);
	}

	private void applyMouse(double mouseX) {
		int fromCenter = Math.max(1, centerX() - (sliderX + 4));

		if (dragging < 0) {
			beforeSeconds = snap(clamp((float) ((centerX() - mouseX) / (double) fromCenter * MAX_ROLL), 0.0F, MAX_ROLL));
		} else if (dragging > 0) {
			afterSeconds = snap(clamp((float) ((mouseX - centerX()) / (double) fromCenter * MAX_ROLL), 0.1F, MAX_ROLL));
		}
	}

	private boolean overSlider(double x, double y) {
		return x >= sliderX && x <= sliderX + sliderWidth
				&& y >= sliderY - 4 && y <= sliderY + sliderHeight + 4;
	}

	/** 滑块正中间（= 快门时刻） */
	private int centerX() {
		return sliderX + sliderWidth / 2;
	}

	/** 把手能移动的半径：两端各留 4px 给把手本身的宽度 */
	private int fromCenter() {
		return Math.max(1, centerX() - (sliderX + 4));
	}

	private int leftHandleX() {
		return centerX() - Math.round(fromCenter() * (beforeSeconds / MAX_ROLL));
	}

	private int rightHandleX() {
		return centerX() + Math.round(fromCenter() * (afterSeconds / MAX_ROLL));
	}

	/** 以 0.1 秒为步进 */
	private static float snap(float seconds) {
		return Math.round(seconds * 10.0F) / 10.0F;
	}

	private static float clamp(float value, float min, float max) {
		return Math.max(min, Math.min(max, value));
	}

	private static String fmt(float seconds) {
		return String.format(Locale.ROOT, "%.1f", seconds);
	}

	// ---------- 按钮文字 ----------

	private Component resolutionText() {
		int[] r = RESOLUTIONS[resolutionIndex];
		return Component.literal("视频分辨率：" + (r[0] <= 0 ? "跟屏幕（原生）" : (r[0] + " × " + r[1])));
	}

	private Component fpsText() {
		int fps = FPS_OPTIONS[fpsIndex];
		return Component.literal("帧率：" + fps + " fps" + (fps > 20 ? "（抓帧 20，其余重复）" : ""));
	}

	private Component stillText() {
		int w = STILL_WIDTHS[stillIndex];
		return Component.literal("静帧：" + (w == 0 ? "显示器原生" : (w + " 宽")));
	}

	private Component hideUiText() {
		return Component.literal("拍照时隐藏 UI：" + (hideUi ? "开" : "关"));
	}

	// ---------- 存档 ----------

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		// 不管点"完成"还是按 ESC，关界面就保存 —— 免得改了开关以为生效了、其实没写进去
		save();

		if (this.minecraft != null) {
			this.minecraft.setScreenAndShow(null);
		}
	}

	private void save() {
		int[] resolution = RESOLUTIONS[resolutionIndex];
		int stillWidth = STILL_WIDTHS[stillIndex];

		String content = """
				# 动态照片的拍照参数（在游戏里也能改）
				stillWidth=%d
				width=%d
				height=%d
				fps=%d
				# 快门之前 / 之后各留多少秒；preRollSeconds=0 就是不预录
				preRollSeconds=%.1f
				afterSeconds=%.1f
				keepFrames=false
				hideUi=%s
				""".formatted(stillWidth, resolution[0], resolution[1],
				FPS_OPTIONS[fpsIndex], beforeSeconds, afterSeconds, hideUi ? "true" : "false");

		Path file = this.minecraft.gameDirectory.toPath().resolve("config").resolve("livephoto.properties");

		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, content, StandardCharsets.UTF_8);
			FrameRecorder.applySettings();
		} catch (IOException ignored) {
			// 写不进去就只是这次不生效
		}
	}

	private static int nearestResolution(int width, int height) {
		for (int i = 0; i < RESOLUTIONS.length; i++) {
			if (RESOLUTIONS[i][0] == width && RESOLUTIONS[i][1] == height) {
				return i;
			}
		}

		return 1;
	}

	private static int nearestIndex(int[] options, int value) {
		if (value <= 0) {
			return 0;
		}

		int best = 0;

		for (int i = 1; i < options.length; i++) {
			if (Math.abs(options[i] - value) < Math.abs(options[best] - value)) {
				best = i;
			}
		}

		return best;
	}
}
