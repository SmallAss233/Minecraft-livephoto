# 26.4 API 摸查笔记

> 这些全是**实测/反编译确认过**的签名，不是猜的。下次开新会话先看这份，能省一晚上。

## 多版本结构（26.1 / 26.2 / 26.3 / 26.4）

- 构建：`tools\build.ps1 -McVersion "26.3-Fabric 0.20.1" [-Deploy]`
  compat 目录取版本号第一段（`26.3-Fabric 0.20.1` → `26.3`）。
- 源码布局：
  - `src/main`、`src/client` —— 所有版本共用
  - `src/compat/<版本>/java/com/livephoto/compat/` —— 只放该版本 API 不一样的类：
    - `GuiCompat`：`blitSprite`（26.4 用 `GuiPipeline.TEXTURED`，26.3/26.2/26.1 用 `RenderPipelines.GUI_TEXTURED`）、
      `openFolder`（26.4/26.3 用 `Blaze3D.openPath`，26.2/26.1 用 `Util.OS.openPath`）、
      `mainRenderTarget`（26.1 是 `client.getMainRenderTarget()`）、
      `fillPixels`（26.1 没有 `NativeImage.getPixelBytes()`，用 `getPixelsABGR()` 自己转）
    - `PhotoSettingsScreen`：`Screen.extractRenderState` 的签名（26.4 是 1 个参数，26.3/26.2/26.1 是 4 个参数）
    - `HudCompat`：26.2+ 用 `client.gui.hud.toggle()`，26.1 用 `Options.hideGui`
    - `Capture`：26.4 用 `copyTextureToBuffer(..., 0)` + `queueFencedTask`；
      26.3/26.2 的签名多一个 `Runnable` 完成回调；26.1 退回原版 `Screenshot`
- 26.2/26.1 的 GPU API 还在 `com.mojang.blaze3d.*`（`systems.GpuDevice` / `buffers.GpuBuffer` / `textures.GpuTexture`），
  26.3 起搬到了 `com.mojang.renderpearl.api.*`。
- **1.21.10 做不了**（本轮结论）：它是混淆版本，编译需要 mappings + 重映射工具链；
  本机 `maven.fabricmc.net` 超时、也没有 tiny-remapper，Gradle/Loom 的下载缓存只有半截 `.part`。
  等网络能通 maven 再用 `gradlew build` 走 Loom 才现实。

## 注册（26.x 的硬性要求）

- 物品：`new Item.Properties().setId(itemKey)` —— 不设就抛 `NullPointerException: Item id not set`
- 方块：`BlockBehaviour.Properties.of()....setId(blockKey)` —— 不设就抛 `NullPointerException: Block id not set`
- `Registry.register(BuiltInRegistries.XXX, key, value)` 照旧
- 方块实体：**没有 Builder 了**，直接 `new BlockEntityType<>(MyBlockEntity::new, Set.of(block))`
- 26.1+ 游戏不再混淆：不需要 mappings，类名就是 `net.minecraft.resources.Identifier` 这种

## 渲染 / 截图

| 需求 | 签名 |
|---|---|
| 抓一帧 | `Screenshot.takeScreenshot(RenderTarget, int downscale, Consumer<NativeImage>)` |
| 主渲染目标 | `Minecraft.gameRenderer.mainRenderTarget()`（`GameRenderer.mainRenderTarget()` 是 public） |
| downscale 限制 | **宽高都必须能被它整除**，否则抛 `IllegalArgumentException` |
| 读回尺寸 | 回调拿到的是 `屏幕宽/downscale × 屏幕高/downscale` 的图 |
| 全屏回读代价 | 每次都是整屏（2560×1440 ≈ 14 MB）拷进 GPU buffer 再 map，**跟 downscale 无关** —— 频率才是关键 |

## 性能：抓帧为什么会卡（实测排查过程）

拿着相机时如果卡，八成是这几条，按严重程度排：

0. **`Screenshot.takeScreenshot` 的 downscale 要求屏幕宽高都能整除**。实测这台机器渲染目标是
   **2560×1377（奇数）**，2 一个都除不尽 → 只能 downscale=1 全分辨率读回：每帧 13.4 MB、
   350 万像素，20 次/秒直接把半个渲染线程吃掉（日志实测：请求→采样平均 **26 ms**）。
   → 现在改成自己实现抓帧（`FrameGrabber`）：复用一块 `GpuBuffer` +
   `copyTextureToBuffer` + `queueFencedTask` 里按目标尺寸采样，绕开整除限制，
   也不再每帧分配 13 MB。输出尺寸跟着设置走（默认屏幕原生，可选 960/1280/1920 等比缩）。
   采样时要**逐行倒着写**（`out.putInt((dstRow*outW + x)*4, px | 0xFF000000)`），因为 GPU 纹理是上下颠倒的。
   注意测量口径：日志里的"请求→采样"主要是**等 GPU fence 的延迟**，不代表 CPU 开销；
   真正吃 CPU 的是"采样"那一项的毫秒数。
1. **抓帧输出尺寸**：现在"跟屏幕"就是**屏幕原生分辨率**（最清晰也最贵）；
   选 960/1280/1920 才等比缩。采样循环预先算好列映射表、直接写像素缓冲，
   全屏 350 万像素时比"每个像素算一次除法 + setPixelABGR"快不少。
   → 全屏下单帧 14.1 MB，环形缓冲 96 MB 只能放 ~6 帧（约 0.3 秒预录），日志会提示。
2. **环形缓冲按“帧数”算，没按内存算**。`预录秒数 * 帧率` 在 fps=60、1440p 下 = 60 帧 × 14.7 MB ≈ **880 MB** 常驻，
   GC 直接抖起来 → 现在按 `HISTORY_BYTES = 96 MB` 封顶，超了丢最老的帧（会打一条带实际秒数的日志）。
2. **视频分辨率跟着“显示器原生”走**，1440p 每帧 14.7 MB，20 次/秒就是 294 MB/s 的回读+写管道。
   现在 `videoSize()` 取「屏幕能被整除的倍数里、像素不超过 1920×1080 的最大分辨率」，
   2560×1440 的屏幕 → 1280×720（每帧 3.7 MB，**而且不用重采样**）。
3. **ffmpeg 队列固定 240 帧**，编码器跟不上就攒 3.5 GB。现在按 64 MB 封顶（720p 约 17 帧），满了直接丢帧。
4. **没有背压**：上一次截图还没回来又发下一次，回读排队。现在 `capturePending` 拦一道（2 秒超时兜底）。
5. `fps` 允许 120 是自欺欺人：抓帧是每 tick 一次，游戏只有 20 tick/秒 → 现在 clamp 到 1..20。
6. ffmpeg 加 `-preset veryfast`，1440p 实时编码才跟得上。

## 拍照设置（config/livephoto.properties）

| 键 | 含义 |
|---|---|
| `stillWidth` | 静帧宽度，0 = 显示器原生 |
| `width` / `height` | 视频分辨率，0 = 跟屏幕（运行时再压到 1080p 以内） |
| `fps` | 抓帧/视频帧率，1..20（每 tick 最多一次，20 就是天花板） |
| `preRollSeconds` | 快门**之前**留多少秒（0 = 不预录，拿相机时完全不抓帧） |
| `afterSeconds` | 快门**之后**录多少秒 |
| `keepFrames` | 额外把每帧存成 PNG（调试用） |
| `hideUi` | 拍照时隐藏 HUD |

- 设置界面里时长是一条**时间轴**：中间黄线 = 快门时刻，左右两根白竖条用鼠标往两边拖，
  分别调 `preRollSeconds` / `afterSeconds`（0.1 秒步进，各 0..5 秒）。
  左边拖到最左就是"不预录"。
- 老配置会自动迁移：`durationSeconds` + `preRoll` → 前后各一半；
  更早的 `historySeconds` / `afterSeconds` 直接读。
- 26.4 的界面是"提取渲染状态"架构：自绘写在 `Screen.extractRenderState(GuiGraphicsExtractor)` 里
  （`fill(x1,y1,x2,y2,argb)` / `text(font, Component, x, y, argb)` /
  `centeredText(font, Component, centerX, y, argb)`），
  鼠标事件直接覆写 `mouseClicked/mouseDragged/mouseReleased(MouseButtonEvent, …)` 最省事，
  比自定义 AbstractWidget 省掉拖拽分发那一套。
- 想长得跟原版滑块一样，就用原版的贴图：
  `blitSprite(GuiPipeline.TEXTURED, Identifier.withDefaultNamespace("widget/slider"), x, y, w, h, 0xFFFFFFFF)`，
  把手是 `widget/slider_handle` / `widget/slider_handle_highlighted`，宽 8、高等于滑块高，
  画在 `把手中心 - 4`。
- 用系统文件管理器打开文件夹：`com.mojang.blaze3d.Blaze3D.openPath(Path)`
  （26.4 里 `Util.OS.openFile` 已经没了，原版点聊天里的 `ClickEvent.OpenFile` 走的就是 Blaze3D.openPath）。

**帧率档位（5/10/20/30/60/120）怎么实现**

- 抓帧最多 20 次/秒（游戏 20 tick/秒），再高只能靠**重复帧**：
  `CAPTURE_FPS` 取「能整除视频帧率、也能整除 20」的最大值，
  `FRAME_REPEAT = FPS / CAPTURE_FPS`（30 → 10×3，60 → 20×3，120 → 20×6）。
- `VideoPipe.offer(image, copies)` 会把同一帧写 `copies` 次再关掉；
  队列元素是 `QueuedFrame(image, copies)`，内存按字节封顶时按单帧算。
- ⚠️ 没有 ffmpeg 的备用路径存的是 PNG 序列（每抓一次一张，没有重复帧），
  `meta.json` / 导出时的帧率必须用 `CAPTURE_FPS` 而不是 `FPS`，否则视频会短掉 N 倍。

- 老配置里的 `historySeconds` / `afterSeconds` 会自动迁移：总长 = 两者之和，`historySeconds > 0` 视为开了预录。
- 实际时长：`HISTORY_FRAMES = round(preRollSeconds*20) / TICKS_PER_FRAME`，
  `AFTER_TICKS = round(afterSeconds*20)`。
- 预录秒数为 0 时 `HISTORY_FRAMES = 0`，`tick()` 直接返回，环形缓冲永远是空的（快门那一刻 `shutterFrameCount = 0`，
  封面仍然用 `still.png`，所以导出不受影响）。

## HUD 隐藏（不用 mixin）

- `net.minecraft.client.gui.Hud`：`public boolean isHidden()` / `public void toggle()`
- 拿法：`Minecraft.getInstance().gui.hud`
- `Options.hideGui` 在 26.4 **已被删除**，全 jar 搜不到这个字符串

## 界面

- 打开界面：`Minecraft.setScreenAndShow(Screen)`（**`setScreen` 已经没了**）
- action bar 消息：`Player.sendOverlayMessage(Component)`（`displayClientMessage(Component, boolean)` 已经没了）
- 当前屏幕：`Minecraft.screen` 在 26.4 是 **private**，没有公开 getter，想判断“界面开着吗”只能另想办法
- `Screen.init()` / `addRenderableWidget(...)` / `Button.builder(...).bounds(...).build()` 都还在
- `isPauseScreen()` / `onClose()` 可以覆写
- 键位：`KeyMapping` 的构造参数从 String 变成了 `KeyMapping.Category` 对象，**还没打通**，所以用的是"蹲下右键"这种物品交互

## 26.4 里删掉/改名的常用东西（踩过）

- `DynamicTexture` → 删了
- `Options.hideGui` → 删了
- `Minecraft.setScreen` → `setScreenAndShow`
- `Player.displayClientMessage` → `sendOverlayMessage`
- `BlockEntityRenderers.register(...)` → 客户端注册表 `BuiltInClientRegistries.BLOCK_ENTITY_RENDERER`
  （key = `ResourceKey.create(ClientRegistries.BLOCK_ENTITY_RENDERER, 方块实体类型 id)`；
   Fabric registry-sync 把 freeze 推迟到 Minecraft 构造末尾，所以客户端初始化里能注册）
- `GpuDevice.createTexture` 的参数顺序是 `(name, usage, format, width, height, depthOrLayers, mipLevels)`，
  传错会抛 `UnsupportedOperationException: Array or 3D textures are not yet supported`

## 构建

- 不用 Gradle/Loom：`tools\build.ps1 -Deploy`，直接拿 `D:\PCL\.minecraft\versions\26.4-Fabric 0.20.1` 当依赖，2 秒编译 + 装进 mods
- 游戏开着时 jar 被占用，会提示"先退出游戏"
- PCL 开了**版本隔离**：真正生效的 mods 在版本文件夹里，不是 `.minecraft\mods`
- PowerShell 执行策略挡住脚本时：`powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools\build.ps1 -Deploy`

## FFmpeg

- 路径：`D:\FFJPG\ffmpeg-master-latest-win64-gpl\bin\ffmpeg.exe`
- 也可以放 `config/livephoto-ffmpeg.txt` 或环境变量 `LIVEPHOTO_FFMPEG`
- 用它做：PNG 序列 → H.264（也做封面转 JPEG —— **Minecraft 的裁剪版 JRE 里没有 JPEG 编码器**，`ImageIO.write(...,"jpg",...)` 会返回 false）
