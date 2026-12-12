# 安装 / 配置 ffmpeg
#
# build.ps1 -Deploy 时会自动调用它；也可以单独跑。
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File tools\install-ffmpeg.ps1
#       已经装了就只做"告诉模组它在哪"；没有就尝试安装
#
#   powershell -ExecutionPolicy Bypass -File tools\install-ffmpeg.ps1 -FfmpegPath "D:\tools\ffmpeg\bin\ffmpeg.exe"
#       用本地的 ffmpeg（自动安装失败时走这条）
#       -FfmpegPath 也接受：
#         · 解压好的目录，例如 "D:\tools\ffmpeg"（会在里面找 bin\ffmpeg.exe）
#         · 官网下载的压缩包，例如 "D:\下载\ffmpeg-release-essentials.zip"（会自动解压到 %LOCALAPPDATA%\LivePhoto\ffmpeg）
#
#   powershell -ExecutionPolicy Bypass -File tools\install-ffmpeg.ps1 -Force
#       忽略缓存，强制重新查找 / 重新安装
#
# 它做的事：
#   1. 如果给了 -FfmpegPath，优先用它（并验证）
#   2. 否则先看这台机器上有没有现成的 ffmpeg（和模组的查找顺序一致）
#   3. 还是没有：有 winget 就用 winget，没有就下载官方静态包解压到 %LOCALAPPDATA%\LivePhoto\ffmpeg
#   4. 验证能跑、且带 libx264（没有 libx264 就编不出视频）
#   5. 把 ffmpeg.exe 的绝对路径写进每个受支持版本的 config\livephoto-ffmpeg.txt
#
# 退出码：0 = 可用；1 = 失败

param(
	[string]$McHome = "",
	[string]$FfmpegPath = "",
	[switch]$Force
)

$ErrorActionPreference = "Stop"

$script:found = $null

function Find-Ffmpeg([string]$mcDir) {
	$candidates = @()

	if ($env:LIVEPHOTO_FFMPEG) { $candidates += $env:LIVEPHOTO_FFMPEG }

	if ($mcDir -ne "") {
		$candidates += (Join-Path $mcDir "config\livephoto-ffmpeg.txt")
	}

	$pathEnv = $env:PATH

	if ($pathEnv) {
		foreach ($entry in ($pathEnv -split ";")) {
			if ([string]::IsNullOrWhiteSpace($entry)) { continue }
			$candidates += (Join-Path $entry "ffmpeg.exe")
		}
	}

	if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA "Microsoft\WinGet\Links\ffmpeg.exe") }
	if ($env:USERPROFILE) { $candidates += (Join-Path $env:USERPROFILE "scoop\shims\ffmpeg.exe") }
	if ($env:ProgramData) { $candidates += (Join-Path $env:ProgramData "chocolatey\bin\ffmpeg.exe") }

	$candidates += "C:\ffmpeg\bin\ffmpeg.exe"
	$candidates += "D:\ffmpeg\bin\ffmpeg.exe"
	$candidates += "D:\FFJPG\ffmpeg-master-latest-win64-gpl\bin\ffmpeg.exe"

	if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA "LivePhoto\ffmpeg\bin\ffmpeg.exe") }

	foreach ($candidate in $candidates) {
		if ([string]::IsNullOrWhiteSpace($candidate)) { continue }
		if (-not (Test-Path $candidate)) { continue }

		# 配置文件里写的是路径本身，不是 ffmpeg.exe
		if ($candidate.EndsWith(".txt")) {
			try {
				$line = (Get-Content $candidate -Raw -Encoding UTF8).Trim()
				if ($line -ne "" -and (Test-Path $line)) { return $line }
			} catch {
				# 读不出来就算了
			}

			continue
		}

		return $candidate
	}

	return $null
}

function Test-Ffmpeg([string]$exe) {
	try {
		$version = ((& $exe -hide_banner -version 2>&1) | Out-String)

		if ($version -notmatch "ffmpeg version") { return $false }

		$encoders = ((& $exe -hide_banner -encoders 2>&1) | Out-String)

		return ($encoders -match "libx264")
	} catch {
		return $false
	}
}

# ---------- 1. 先找现成的 ----------
if ($McHome -ne "" -and -not (Test-Path (Join-Path $McHome "versions"))) {
	throw "指定的 Minecraft 目录不对：$McHome"
}

# 玩家自己指了路径：优先用他的
if ($FfmpegPath -ne "") {
	if (-not (Test-Path $FfmpegPath)) {
		Write-Host ("[错误] -FfmpegPath 指的文件/目录不存在：" + $FfmpegPath) -ForegroundColor Red
		Write-Host "        指向 ffmpeg.exe、解压后的文件夹，或官网下载的 zip 都可以。" -ForegroundColor Yellow
		exit 1
	}

	$resolved = $null

	if ((Get-Item $FfmpegPath).PSIsContainer) {
		# 目录：优先 bin\ffmpeg.exe，其次任意层级的 ffmpeg.exe
		$inBin = Join-Path $FfmpegPath "bin\ffmpeg.exe"

		if (Test-Path $inBin) {
			$resolved = $inBin
		} else {
			$any = Get-ChildItem $FfmpegPath -Recurse -Filter "ffmpeg.exe" -ErrorAction SilentlyContinue | Select-Object -First 1
			if ($any) { $resolved = $any.FullName }
		}
	} elseif ($FfmpegPath.EndsWith(".zip", [StringComparison]::OrdinalIgnoreCase)) {
		# 压缩包：解开再用
		Write-Host "解压 ffmpeg 压缩包……"

		$target = Join-Path $env:LOCALAPPDATA "LivePhoto\ffmpeg"

		if (Test-Path $target) { Remove-Item $target -Recurse -Force }
		New-Item -ItemType Directory -Force -Path $target | Out-Null

		Expand-Archive -Path $FfmpegPath -DestinationPath $target -Force

		$any = Get-ChildItem $target -Recurse -Filter "ffmpeg.exe" -ErrorAction SilentlyContinue |
			Where-Object { $_.FullName -like "*\bin\*" } |
			Select-Object -First 1

		if ($any) { $resolved = $any.FullName }
	} else {
		$resolved = (Get-Item $FfmpegPath).FullName
	}

	if (-not $resolved) {
		Write-Host ("[错误] 在 " + $FfmpegPath + " 里没找到 ffmpeg.exe") -ForegroundColor Red
		Write-Host "        请确认路径指向 ffmpeg.exe 本身、或解压后含 bin\ffmpeg.exe 的目录。" -ForegroundColor Yellow
		exit 1
	}

	Write-Host ("使用本地 ffmpeg: " + $resolved)
	$script:found = $resolved
}

if (-not $Force -and -not $script:found) {
	$script:found = Find-Ffmpeg $McHome
}

# ---------- 2. 没有就装 ----------
if (-not $script:found) {
	$winget = Get-Command winget.exe -ErrorAction SilentlyContinue

	if ($winget) {
		Write-Host "用 winget 安装 ffmpeg……"
		& $winget.Source install --id Gyan.FFmpeg --exact --silent --accept-package-agreements --accept-source-agreements
		$script:found = Find-Ffmpeg $McHome
	}

	if (-not $script:found) {
		Write-Host "下载 ffmpeg 静态包……"

		$target = Join-Path $env:LOCALAPPDATA "LivePhoto\ffmpeg"
		$zip = Join-Path $env:TEMP "livephoto-ffmpeg.zip"
		$urls = @(
			"https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip",
			"https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip"
		)

		$downloaded = $false

		foreach ($url in $urls) {
			try {
				Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing -TimeoutSec 300
				$downloaded = $true
				break
			} catch {
				Write-Host ("  下载失败: " + $url)
			}
		}

		if (-not $downloaded) {
			throw ("下载 ffmpeg 失败（网络不通？）。`n  · 如果你本地已经有 ffmpeg，直接指定它：`n      powershell -File tools\build.ps1 -All -Deploy -FfmpegPath ""D:\你的\ffmpeg\bin\ffmpeg.exe""`n  · 或者手动下载 https://www.gyan.dev/ffmpeg/builds/ 的 release-essentials.zip，`n    然后：-FfmpegPath ""D:\下载\ffmpeg-release-essentials.zip""（会自动解压）")
		}

		if (Test-Path $target) { Remove-Item $target -Recurse -Force }
		New-Item -ItemType Directory -Force -Path $target | Out-Null

		Expand-Archive -Path $zip -DestinationPath $target -Force
		Remove-Item $zip -Force -ErrorAction SilentlyContinue

		$exe = Get-ChildItem $target -Recurse -Filter "ffmpeg.exe" | Where-Object { $_.FullName -like "*\bin\*" } | Select-Object -First 1

		if ($exe) { $script:found = $exe.FullName }
	}
}

if (-not $script:found) {
	throw ("没能装上 ffmpeg。`n  · 用本地的 ffmpeg：-FfmpegPath ""D:\你的\ffmpeg\bin\ffmpeg.exe""（目录或 zip 也行）`n  · 或者手动把路径写进各版本的 config\livephoto-ffmpeg.txt")
}

# ---------- 3. 验证 ----------
Write-Host ("ffmpeg: " + $script:found)

if (-not (Test-Ffmpeg $script:found)) {
	Write-Host "[警告] 这个 ffmpeg 跑不起来，或者缺 libx264 —— 视频会编不出来。" -ForegroundColor Yellow
	Write-Host "        换一个带 libx264 的 GPL 完整包，或者用 -FfmpegPath 指定另一个。" -ForegroundColor Yellow
	exit 1
}

$versionLine = ((& $script:found -hide_banner -version 2>&1) | Select-Object -First 1)
Write-Host ("  " + $versionLine)
Write-Host "  libx264: OK"

# ---------- 4. 写进每个受支持版本的 config ----------
if ($McHome -eq "") {
	# 和 build.ps1 一样的探测顺序
	foreach ($candidate in @(
			(Join-Path $env:APPDATA ".minecraft"),
			(Join-Path $env:USERPROFILE ".minecraft"),
			"D:\PCL\.minecraft",
			"C:\PCL\.minecraft",
			"E:\PCL\.minecraft"
		)) {
		if ((Test-Path (Join-Path $candidate "versions")) -and
			@(Get-ChildItem (Join-Path $candidate "versions") -Directory -ErrorAction SilentlyContinue | Where-Object {
					Test-Path (Join-Path $_.FullName "mods\livephoto-*.jar")
				}).Count -gt 0) {
			$McHome = $candidate
			break
		}
	}
}

if ($McHome -eq "") {
	Write-Host "没找到装着 Live Photo 的版本目录，跳过配置写入。" -ForegroundColor Yellow
	exit 0
}

$written = 0

foreach ($dir in (Get-ChildItem (Join-Path $McHome "versions") -Directory)) {
	$mods = Join-Path $dir.FullName "mods"

	if (-not (Test-Path $mods)) { continue }
	if (-not (Get-ChildItem $mods -Filter "livephoto-*.jar" -ErrorAction SilentlyContinue)) { continue }

	$configDir = Join-Path $dir.FullName "config"
	New-Item -ItemType Directory -Force -Path $configDir | Out-Null

	$file = Join-Path $configDir "livephoto-ffmpeg.txt"
	[System.IO.File]::WriteAllText($file, $script:found, (New-Object System.Text.UTF8Encoding($false)))

	Write-Host ("  已写入 " + $file)
	$written++
}

if ($written -eq 0) {
	Write-Host "没找到装着 Live Photo 的版本目录，跳过配置写入。" -ForegroundColor Yellow
}

exit 0
