# Live Photo（动态照片）

把手机相机里那个「动态照片」搬进 Minecraft：按下快门，留住那一刻**前后几秒钟**的画面，
导出的 `live.jpg` 直接丢进手机相册就能播。

> 本质是 Motion Photo：`JPEG + MP4 + XMP 元数据` 拼成一个文件，安卓相册认这个格式。

![相机贴图](docs/camera.png)

## 支持版本

| Minecraft | 加载器 | 状态 |
|---|---|---|
| 26.4 | Fabric | ✅ 已验证 |
| 26.3 | Fabric | ✅ |
| 26.2 | Fabric | ✅（抓帧走客户端截图 API） |
| 26.1 | Fabric | ✅（抓帧走原版 Screenshot） |
| 1.21.10 及更早 | — | ❌ 不支持（那个版本还是混淆的，需要另一套构建链） |

需要 **Fabric Loader ≥ 0.20.1**、**JDK 25**（游戏端）、对应的 **Fabric API**。

## 玩家怎么装

> 完整版（含各种特殊情况、故障排查）见 **[docs/INSTALL.md](docs/INSTALL.md)**。


1. 装好 Fabric（对应你的 Minecraft 版本）
2. 下载对应版本的 jar，和 **Fabric API** 一起丢进 `<版本目录>/mods`
3. **ffmpeg 必需**：没有它就不会生成手机能播的 live.jpg（用下面的构建脚本部署时会自动装好）

进游戏后：

| 操作 | 效果 |
|---|---|
| 右键照相机 | 拍照（含前后几秒的动态） |
| **蹲下 + 右键** | 打开拍照设置 |
| 合成 | 按钮 + 玻璃 + 6 铁锭 + 红石 |
| 快速获取 | `/give @s livephoto:camera` |

照片存在 `游戏目录/livephoto/photo-<时间戳>/`，设置里有「打开照片文件夹」按钮。

### ffmpeg（可选）

按顺序找：环境变量 `LIVEPHOTO_FFMPEG` → `config/livephoto-ffmpeg.txt`（一行路径）
→ `PATH` → winget / scoop / choco 的默认位置。

最省事：

```powershell
winget install Gyan.FFmpeg
```

没装时游戏内会在聊天栏提示，并给一个可点的下载链接。

**部署时会自动处理好这一步**（因为动态照片就是这个模组的核心功能）：

- 先找现成的 ffmpeg（含 winget / scoop / choco 的默认安装位置）
- 没有就用 `winget install Gyan.FFmpeg`，再没有就下载官方静态包到 `%LOCALAPPDATA%\LivePhoto\ffmpeg`
- 验证 `libx264` 可用（缺这个编不出视频）
- 把绝对路径写进**每个受支持版本**的 `config\livephoto-ffmpeg.txt`

它**不改系统 PATH**，想撤销删掉那个 txt 就行。只想编译不要 ffmpeg 的话加 `-SkipFfmpeg`。

### 自动安装失败怎么办

公司电脑没权限、没网、或者 winget 不可用时，直接指定你本地的 ffmpeg：

```powershell
# 指向 exe
powershell -File tools\build.ps1 -All -Deploy -FfmpegPath "D:\tools\ffmpeg\bin\ffmpeg.exe"

# 指向解压后的文件夹（会自动找 bin\ffmpeg.exe）
powershell -File tools\build.ps1 -All -Deploy -FfmpegPath "D:\tools\ffmpeg"

# 指向官网下载的压缩包（会自动解压到 %LOCALAPPDATA%\LivePhoto\ffmpeg）
powershell -File tools\build.ps1 -All -Deploy -FfmpegPath "D:\下载\ffmpeg-release-essentials.zip"
```

脚本会验证这个 ffmpeg 能跑、且带 `libx264`，然后写进各版本的配置。单独运行时同理：

```powershell
powershell -ExecutionPolicy Bypass -File tools\install-ffmpeg.ps1 -FfmpegPath "D:\tools\ffmpeg"
```

## 开发者 / AI 怎么构建

**不需要改任何路径**：脚本会自己找 Minecraft 目录、JDK 25、以及本机装了哪些受支持的版本。

```powershell
# 构建所有已安装且受支持的版本（26.1 / 26.2 / 26.3 / 26.4）
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All

# 构建 + 直接装进每个版本的 mods
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All -Deploy

# 只弄一个版本
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -Version 26.4 -Deploy

# 自动探测不到（或装了多个启动器）时手动指定
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -McHome "D:\PCL\.minecraft" -All -Deploy
```

| 参数 | 说明 |
|---|---|
| `-All` | 构建所有受支持的已装版本 |
| `-Version <26.4\|"26.4-Fabric 0.20.1">` | 只构建指定版本 |
| `-Deploy` | 构建完复制到该版本的 `mods`（会先删旧的 `livephoto-*.jar`） |
| `-SkipFfmpeg` | 跳过 ffmpeg 配置（**默认会配**：找到就写进 `config/livephoto-ffmpeg.txt`，没有就装） |
| `-FfmpegPath <路径>` | 用你本地的 ffmpeg：可以是 `ffmpeg.exe`、解压后的文件夹，或官网下载的 zip |
| `-McHome <路径>` | 手动指定 `.minecraft` 目录 |
| `-Jdk <路径>` | 手动指定 JDK 25 目录 |

退出码：`0` 成功；`1` 有版本编译/打包/部署失败。产物在 `build/livephoto-<版本>-<mc>.jar`。

> 网络允许的话，也可以用仓库自带的 Gradle 工程走标准 Loom 构建（gradlew build，目前只覆盖 26.4）。uild.ps1 不依赖网络，是离线主路径。

> 给 AI agent 的完整部署说明见 [AGENTS.md](AGENTS.md)。

## 项目结构

```
livephoto/
├── src/
│   ├── main/          公共端：物品注册、配方、资源
│   ├── client/        客户端：拍照、抓帧、导出
│   └── compat/        按版本分的适配层（只放差异类）
│       ├── 26.4/      原版：GuiPipeline / Blaze3D.openPath
│       ├── 26.3/      RenderPipelines / copyTextureToBuffer 带回调
│       ├── 26.2/      GPU API 还在 blaze3d 包下
│       └── 26.1/      没有 Hud / GpuDevice.map，抓帧退回 Screenshot
├── tools/
│   ├── build.ps1          一键构建 / 部署（自动探测）
│   └── make_camera_icon.py 生成相机贴图（可复现）
├── data/              配方 & 配方书解锁
└── NOTES.md           开发时的 API 摸查笔记（含踩坑记录）
```

## 各版本差异（兼容层在做什么）

| 差异点 | 26.4 | 26.3 / 26.2 / 26.1 |
|---|---|---|
| GUI 贴图管道 | `GuiPipeline.TEXTURED` | `RenderPipelines.GUI_TEXTURED` |
| `Screen.extractRenderState` | 1 个参数 | 4 个参数（多鼠标坐标 + partialTick） |
| 开文件夹 | `Blaze3D.openPath` | `Util.OS.openPath` |
| HUD 显隐 | `client.gui.hud.toggle()` | 26.1 用 `Options.hideGui` |
| 抓帧 | `copyTextureToBuffer(...)` + `queueFencedTask` | 26.3/26.2 回调形式；26.1 用原版 `Screenshot` |

## 故障排查

| 现象 | 原因 / 处理 |
|---|---|
| `/give` 提示未知物品 | jar 和 MC 版本不匹配，或没装 Fabric API |
| 只有 `still.png` 没有 `live.jpg` | 没找到 ffmpeg（游戏内会提示，点链接看方法） |
| 拿着相机掉帧 | 设置里把「预录」拉到最左，或降分辨率 / 帧率 |
| 设置界面显示不全 | 已按屏幕高度自动压缩行距，若仍溢出请反馈 |
| 换版本后加载失败 | 检查 jar 文件名里的版本号是否与游戏一致 |

## 许可

CC0 1.0（见 [LICENSE](LICENSE)）——随便拿去改、拿去发。
