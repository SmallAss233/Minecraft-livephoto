# AGENTS.md — 给 AI agent 的部署说明

这个仓库可以用**一条命令**完成构建与安装，不需要任何手工改路径。
如果你是被要求"帮我把这个模组装上"的 AI，照下面的步骤做即可。

## 目标

在这台 Windows 机器上，把 Live Photo 装进用户已有的 Minecraft（Fabric）版本里。

## 前置检查

```powershell
# 1) 有没有 JDK 25？（没有就先装：winget install Microsoft.OpenJDK.25 或 https://adoptium.net）
javac -version

# 2) 有没有 Minecraft 目录？（脚本会自己找，找不到才需要 -McHome）
Test-Path "$env:APPDATA\.minecraft"
```

## 执行

```powershell
# 在仓库根目录（有 src/ 和 tools/ 的那层）
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All -Deploy
```

脚本会依次：

1. 自动定位 `.minecraft`（候选：`%APPDATA%\.minecraft`、`D:\PCL\.minecraft` 等，取"可构建版本最多"的那个）
2. 自动定位 JDK 25（`JAVA_HOME` → 常见安装目录 → PATH）
3. 枚举 `versions\*` 里我们支持的版本（26.1 / 26.2 / 26.3 / 26.4）
4. 对每个版本：拼 classpath（游戏 jar + libraries + 解包的 Fabric API 模块）→ `javac` → 打 jar
5. 把 `build\livephoto-<版本>-<mc>.jar` 复制到对应 `versions\<版本>\mods\`，并先删掉旧的 `livephoto-*.jar`

### ffmpeg 是必需项，部署时会自动配好

这个模组的核心功能就是"动态照片"，没有 ffmpeg 就生成不了 `live.jpg`，所以上面的 `-Deploy` **默认会**把 ffmpeg 配好：

1. 先找现成的 ffmpeg（环境变量 / 各版本 `config\livephoto-ffmpeg.txt` / PATH / winget、scoop、choco 的默认位置 / 常见目录）
2. 没有就用 `winget install Gyan.FFmpeg`（静默）
3. 还是没有，就下载官方静态包解压到 `%LOCALAPPDATA%\LivePhoto\ffmpeg`
4. 验证可执行且带 `libx264`
5. 把绝对路径写进每个受支持版本的 `config\livephoto-ffmpeg.txt`

**不改系统 PATH**，撤销只需删掉那个 txt。只有显式加 `-SkipFfmpeg` 才跳过。

如果最终 ffmpeg 没配好，脚本会打印 `[FAIL] ffmpeg 未就绪` 并 **exit 1** —— 此时 jar 已经装好了，只是动态照片功能不完整。这时候**不要放弃部署**，改用玩家本地的 ffmpeg 再跑一次：

```powershell
# 三种写法都行：ffmpeg.exe / 解压后的文件夹 / 官网下载的 zip
powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All -Deploy -FfmpegPath "D:\tools\ffmpeg"
```

脚本会验证 `libx264` 后写进各版本配置。若玩家也没有本地 ffmpeg，再让他手动下载
https://www.gyan.dev/ffmpeg/builds/ （选 release-essentials.zip），下载完用 `-FfmpegPath` 指过去即可。

## 验收标准（务必逐条确认）

```powershell
# A. 退出码必须是 0（脚本最后会打印 [OK]/[FAIL] 汇总表）
# B. 每个目标版本的 mods 里，有且只有一个 livephoto jar
Get-ChildItem "D:\PCL\.minecraft\versions\*\mods\livephoto-*.jar"

# C. jar 里的 minecraft 依赖必须和它所在版本的号一致（否则游戏会拒绝加载）
#    26.4 的 jar → "~26.4"，26.3 → "~26.3"，以此类推
```

C 项可以用一条 PowerShell 快速验证：

```powershell
Add-Type -AssemblyName System.IO.Compression.FileSystem
Get-ChildItem "<MC目录>\versions\*\mods\livephoto-*.jar" | ForEach-Object {
    $z = [System.IO.Compression.ZipFile]::OpenRead($_.FullName)
    $e = $z.Entries | Where-Object { $_.FullName -eq "fabric.mod.json" }
    $sr = New-Object System.IO.StreamReader($e.Open())
    $text = $sr.ReadToEnd(); $sr.Dispose(); $z.Dispose()
    "$($_.Name) -> " + ([regex]::Match($text, '"minecraft":\s*"([^"]+)"')).Groups[1].Value
}
```

## 常见失败与处理

| 失败 | 处理 |
|---|---|
| `找不到 JDK 25+` | 装 JDK 25，或加 `-Jdk "C:\path\to\jdk-25"` |
| `找不到装有支持版本的 Minecraft 目录` | 加 `-McHome "<.minecraft 路径>"`；确认该目录下 `versions\<26.x>\<26.x>.jar` 存在 |
| `mods 里没有 fabric-api` → 该版本被跳过 | 提醒用户先装对应版本的 Fabric API；其余版本仍会正常构建 |
| `Minecraft 正开着，旧 jar 删不掉` | 让用户完全退出游戏后重跑（不要强行删除正在被占用的文件） |
| 编译报错 | 把报错发回给用户，不要自行修改 `src/compat` 之外的东西 |

## 约束

- **不要**修改用户的 Minecraft 存档、选项、其他模组
- **不要**安装 Gradle / 下载 Minecraft —— 这个仓库不依赖它们，只用本机已装的东西编译
- `build/`、`.gradle/`、`export/`、`backup/` 是本地产物，不要提交
- 需要改版本支持范围时，新增 `src/compat/<版本号>/java/com/livephoto/compat/` 下的适配类
