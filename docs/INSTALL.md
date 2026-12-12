# 安装指南（完整版）

面向玩家。装完能得到什么：手里一把相机，右键拍照，导出的 `live.jpg` 丢进手机相册就能播。

> 已经在玩 Fabric 的，可以看 [快速开始](#快速开始3-步)；第一次接触 mod 的，从头往下读。

---

## 目录

- [先确认你的情况](#先确认你的情况)
- [完整步骤](#完整步骤)
- [联机 / 服务器](#联机--服务器)
- [各种特殊情况](#各种特殊情况)
- [装完自查清单](#装完自查清单)
- [故障排查](#故障排查)
- [让 AI 一键部署](#让-ai-一键部署)

---

## 先确认你的情况

| 情况 | 从哪开始 |
|---|---|
| 没装过任何 mod，纯原版 | 从 [① 确认版本](#-确认游戏版本) 开始，全流程 |
| 已经在玩 Fabric + 其他 mod | 跳过 ①②，从 [③ Fabric API](#-安装-fabric-api) 开始 |
| 想和朋友联机（开服务器） | 全流程 + [联机](#联机--服务器) 一节 |
| 用 PCL / HMCL（版本隔离） | 注意 [④](#-放-jar-文件) 里的目录说明，别放错地方 |

### 快速开始（3 步）

如果你已经有 Fabric + 对应版本的 Fabric API：

1. 把 `livephoto-0.1.0-<你的版本>.jar` 放进 `mods`
2. 装 ffmpeg（`winget install Gyan.FFmpeg`，或见 [⑤](#-安装-ffmpeg动态照片的关键)）
3. 进游戏，合成或用 `/give @s livephoto:camera`

---

## 完整步骤

### ① 确认游戏版本

按 `F3` 或在主菜单左下角看版本号，例如 `26.4`。

**版本号决定你下哪个 jar**，四选一：

| 你的版本 | 用的 jar |
|---|---|
| 26.4（含 26.4.x） | `livephoto-0.1.0-26.4.jar` |
| 26.3 | `livephoto-0.1.0-26.3.jar` |
| 26.2 | `livephoto-0.1.0-26.2.jar` |
| 26.1 | `livephoto-0.1.0-26.1.jar` |

> 放错版本会在启动时直接报错：
> `模组 'Live Photo' (livephoto) 需要 'Minecraft' 的 从 26.3（含）到 26.4-（不含），但已安装 26.4 不对`
> 看到这句说明 jar 拿错了，换成对应版本即可。

### ② 安装 Fabric Loader（首次才需要）

1. 打开 <https://fabricmc.net/use/installer/> ，下载 **Installer**
2. 运行 → **Client** 选项卡 → 选择你的 Minecraft 版本 → **Install**
3. 启动器里会多出一个 `fabric-loader-<版本>` 配置

**PCL / HMCL 用户**：不用装 Fabric Installer，直接在启动器里「安装新版本 → Fabric」，选对 Minecraft 版本和 Loader 版本（≥ 0.20.1）。

**Java 不用单独装**：26.x 要求 Java 25，启动器会自动带。

### ③ 安装 Fabric API

去 CurseForge 或 Modrinth 搜 **Fabric API**，下载**和你 Minecraft 版本一致**的那个。

| 你的版本 | Fabric API 文件名大概是 |
|---|---|
| 26.4 | `fabric-api-0.169.3+26.4.jar` |
| 26.3 | `fabric-api-x.x.x+26.3.jar` |
| 26.2 | `fabric-api-x.x.x+26.2.jar` |
| 26.1 | `fabric-api-x.x.x+26.1.jar` |

⚠️ 文件名里 `+26.4` 这一截就是版本标记，必须对得上。

### ④ 放 jar 文件

把**两个文件**放进 `mods` 目录：

```
livephoto-0.1.0-<你的版本>.jar
fabric-api-xxx+<你的版本>.jar
```

#### `mods` 目录在哪？

**官方启动器**

```
%APPDATA%\.minecraft\mods
```

**PCL / HMCL（开了版本隔离，最常见）**

```
<PCL目录>\.minecraft\versions\<版本名>\mods
```

例如：`D:\PCL\.minecraft\versions\26.4-Fabric 0.20.1\mods`

判断方法：那个版本文件夹里有**同名的 `.jar` 和 `.json`**，就是它。

> ⚠️ 放成 `.minecraft\mods` 会**完全不生效**——这是最常见的「我明明放进去了却没反应」。

**不确定的话**：随便进一次游戏，看主菜单后打开 `logs\latest.log`，第一行是

```
Loading Minecraft 26.4 with Fabric Loader 0.20.1
```

这行所在的目录旁边就是你的 `mods`。

### ⑤ 安装 ffmpeg（动态照片的关键）

**不装会怎样**：拍照只得到 `still.png` + 一堆 `frame_*.png`，**没有** `live.jpg`——手机里看不到会动的照片。

#### 方式 1：winget（最省事）

```powershell
winget install Gyan.FFmpeg
```

装完**不用重启游戏**：模组会直接扫描 winget 的安装目录。

#### 方式 2：手动下载

1. 打开 <https://www.gyan.dev/ffmpeg/builds/>
2. 下 **release-essentials.zip**
3. 解压到任意位置，例如 `D:\tools\ffmpeg`
4. 确认里面有 `bin\ffmpeg.exe`

然后二选一：

- 用仓库里的脚本：`-FfmpegPath "D:\tools\ffmpeg"`（见 [让 AI 一键部署](#让-ai-一键部署)）
- 或者手动新建 `<版本目录>\config\livephoto-ffmpeg.txt`，里面只写一行：
  ```
  D:\tools\ffmpeg\bin\ffmpeg.exe
  ```

> ⚠️ 一定要用带 **libx264** 的构建（Gyan / BtbN 的 GPL 完整包都有）。缺 libx264 会报「视频编码失败」。

#### 方式 3：让脚本自动装

```powershell
powershell -File tools\build.ps1 -All -Deploy
```

它会自动找 / 装 ffmpeg 并写好各版本的配置。

#### 装完怎么确认

游戏里 **蹲下右键相机 → 设置界面最后一行**：

- `ffmpeg：已找到（可导出动态照片）` ✅
- `ffmpeg：未找到（点这里看怎么装）` ❌ 点一下，聊天栏会给下载链接

### ⑥ 启动游戏，确认模组加载

进主菜单后，`logs\latest.log` 里应该有两行：

```
Live Photo 公共端初始化完成
Live Photo 客户端初始化完成（蹲下右键相机打开设置）
```

有这两行 = 加载成功。

### ⑦ 拿到相机

**方法 1：合成**（生存模式）

```
┌──────┬──────┬──────┐
│ 按钮 │ 玻璃 │ 铁锭 │
├──────┼──────┼──────┤
│ 铁锭 │ 红石 │ 铁锭 │
├──────┼──────┼──────┤
│ 铁锭 │ 铁锭 │ 铁锭 │
└──────┴──────┴──────┘
```

按钮任何材质都行。共消耗 **6 铁锭 + 1 按钮 + 1 玻璃 + 1 红石**。

配方书里搜「照相机」也能找到（捡到红石后解锁）。

**方法 2：命令**（创造 / 开了作弊）

```
/give @s livephoto:camera
```

**方法 3：创造模式物品栏**

「工具与实用物品」那一页，翻到后面。

### ⑧ 拍照

| 操作 | 效果 |
|---|---|
| **右键** | 按快门（录前后几秒） |
| **蹲下 + 右键** | 打开设置界面 |

第一次拿到相机时，屏幕上方会飘一行提示：`右键拍照 · 蹲下右键打开设置`（只提示一次）。

### ⑨ 设置界面

```
视频分辨率：跟屏幕（原生）    ← 点一下切换 720p / 1080p
帧率：30 fps（抓帧 20，其余重复）
[ 前 0.0 ＋ 后 5.0 秒（共 5.0 秒） ]   ← 两个把手，可以往两边拉
静帧：显示器原生
拍照时隐藏 UI：关
打开照片文件夹
ffmpeg：已找到（可导出动态照片）
完成
```

**卡的话**：把时间轴左边的把手拉到最左（不预录），或者把分辨率降一档。

### ⑩ 取照片

点「打开照片文件夹」，或者手动去：

```
<游戏目录>\livephoto\photo-<时间戳>\
```

| 文件 | 说明 |
|---|---|
| `live.jpg` | **动态照片**，丢进安卓相册能播（需要 ffmpeg） |
| `live.mp4` | **普通视频**，iPhone / 电脑 / 任何播放器都能看（需要 ffmpeg） |
| `still.png` | 全分辨率静帧 |
| `frame_001.png`… | 帧序列（没有 ffmpeg 时才生成） |
| `meta.json` | 这次拍照的参数记录 |

---

## 联机 / 服务器

| 场景 | 要做什么 |
|---|---|
| 单人 | 只装客户端 |
| 局域网 / 自己开服 | **服务端也要装同一个 jar**（模组注册了物品和配方，服务端没有会显示成未知物品） |
| 别人的服务器 | 问服主装不装；不装的话这个物品在服务端不存在，基本没法用 |

照片**只存在各自客户端的** `livephoto\` 文件夹，不会上传，别人也看不到你的照片。

---

## 各种特殊情况

### 已经装了别的 mod（Sodium / Iris / JEI / 小地图…）

直接共存。已实测和 Sodium、Iris、JEI、Xaero 小地图一起跑没问题。

### 玩的是 26.4.1

`~26.4` 允许 26.4.x，理论上能加载；但只在 **26.4** 上验证过。真出问题就换回 26.4。

### 有多个版本共存

每个版本的 `mods` 独立，各自放各自版本的 jar，不用卸载。

### 公司电脑 / 没网 / 没管理员权限

- Fabric、Fabric API、jar 都可以先在家下好再拷过去
- ffmpeg 用「方式 2」解压到任意目录 + 写 `config/livephoto-ffmpeg.txt`，**不需要管理员权限、不改 PATH**
- 实在装不了：模组照样能拍照，只是没有 `live.jpg`

### 用的是整合包

直接丢进整合包的 `mods` 目录即可。本模组不加光影、不改渲染流程，冲突风险低。

---

## 装完自查清单

- [ ] 启动没崩
- [ ] 日志有 `Live Photo 客户端初始化完成`
- [ ] 物品栏 / 合成里有「照相机」
- [ ] 右键能拍照，屏幕有提示
- [ ] `livephoto\photo-*\` 里出现 `still.png`
- [ ] 有 `live.jpg`（= ffmpeg 装好了）
- [ ] 蹲下右键能打开设置界面

---

## 故障排查

| 现象 | 原因 | 解决 |
|---|---|---|
| 启动崩溃：`Incompatible mods found` | jar 和游戏版本不匹配 | 换对应版本的 jar |
| 启动崩溃：`requires fabric-api` | 没装 Fabric API 或版本不对 | 下对应版本的 Fabric API |
| 启动崩溃：`Duplicate mod livephoto` | mods 里有两个 livephoto jar | 删掉多余的 |
| `/give` 提示未知物品 | 模组没加载（版本不对 / 放错目录） | 看日志确认 |
| 相机右键没反应 | 手上不是相机 | 确认手持 |
| 拍完只有 `still.png` | 没装 ffmpeg | 见 [⑤](#-安装-ffmpeg动态照片的关键) |
| 聊天栏提示 `没找到 ffmpeg` | 同上 | 点聊天栏里的链接 |
| 拿着相机掉帧 | 预录开着 + 原生分辨率 | 设置里把手拉到 0，或降分辨率 |
| 设置界面按钮被截掉 | 旧版本布局问题 | 0.1.0 已修；仍有问题请反馈 |
| 照片在手机里不动 | 没生成 `live.jpg`，或相册不支持 Motion Photo | 确认有 `live.jpg`；用系统相册 / Google 相册打开 |
| 换电脑后配置没了 | 配置在 `config\livephoto.properties` | 把这个文件拷过去 |

---

## 让 AI 一键部署

如果玩家折腾不动，可以把仓库给他，让他的 AI 跑：

```powershell
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All -Deploy
```

自动探测游戏目录、JDK、已装版本，构建 + 部署 + 配好 ffmpeg，最后打印 `[OK]/[FAIL]` 汇总表。

自动装 ffmpeg 失败时（没网 / 没 winget），用本地已有的：

```powershell
powershell -File tools\build.ps1 -All -Deploy -FfmpegPath "D:\tools\ffmpeg"
```

细节见 [AGENTS.md](../AGENTS.md)。
