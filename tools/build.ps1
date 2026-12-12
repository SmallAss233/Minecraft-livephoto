# Live Photo · 一键构建 / 部署
#
# 这个脚本不需要改任何路径：它会自己找 Minecraft 目录、自己找 JDK、自己找支持的版本。
#
# 常用：
#   powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All
#       构建所有已安装且支持的版本（26.1 / 26.2 / 26.3 / 26.4）
#
#   powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All -Deploy
#       构建 + 直接装进每个版本的 mods 目录
#
#   powershell -ExecutionPolicy Bypass -File tools\build.ps1 -Version 26.4 -Deploy
#       只弄某个版本
#
#   powershell -ExecutionPolicy Bypass -File tools\build.ps1 -All -Deploy -SkipFfmpeg
#       跳过 ffmpeg（只想编译/只想要静帧时才用；默认会把它配好）
#
#   powershell -ExecutionPolicy Bypass -File tools\build.ps1 -McHome "D:\PCL\.minecraft" -All -Deploy
#       自动探测不到（或有多个游戏目录）时手动指定
#
# 退出码：0 = 成功；1 = 有版本编译/打包/部署失败（缺 fabric-api 的算跳过，不算失败）

param(
	[string]$McHome = "",
	[string]$Version = "",
	[switch]$All,
	[switch]$Deploy,
	[switch]$SkipFfmpeg,
	[string]$FfmpegPath = "",
	[string]$Jdk = ""
)

$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot
$compatRoot = Join-Path $projectRoot "src\compat"

# 支持的版本号 = src\compat 下的目录名
$supported = @(Get-ChildItem $compatRoot -Directory | ForEach-Object { $_.Name })

function Get-VersionTag([string]$name) {
	return ($name -split "-")[0]
}

function ConvertTo-Sortable([string]$tag) {
	$numbers = @()

	foreach ($part in ($tag -split "\.")) {
		$n = 0

		if ([int]::TryParse($part, [ref]$n)) { $numbers += $n } else { $numbers += 0 }
	}

	while ($numbers.Count -lt 3) { $numbers += 0 }

	return ("{0:D3}.{1:D3}.{2:D3}" -f $numbers[0], $numbers[1], $numbers[2])
}

# 列出某个游戏目录里"装了、且我们支持"的版本
function Get-SupportedVersions([string]$mcDir) {
	$list = @()

	if ([string]::IsNullOrWhiteSpace($mcDir)) { return $list }
	if (-not (Test-Path (Join-Path $mcDir "versions"))) { return $list }

	foreach ($dir in (Get-ChildItem (Join-Path $mcDir "versions") -Directory)) {
		$json = Join-Path $dir.FullName ($dir.Name + ".json")
		$jar = Join-Path $dir.FullName ($dir.Name + ".jar")

		if (-not (Test-Path $json) -or -not (Test-Path $jar)) { continue }

		$tag = Get-VersionTag $dir.Name

		if ($supported -notcontains $tag) { continue }

		$apiCount = @(Get-ChildItem (Join-Path $dir.FullName "mods\fabric-api-*.jar") -ErrorAction SilentlyContinue).Count

		$list += [pscustomobject]@{
			Name   = $dir.Name
			Dir    = $dir.FullName
			Jar    = $jar
			Tag    = $tag
			HasApi = ($apiCount -gt 0)
			Sort   = (ConvertTo-Sortable $tag)
		}
	}

	return $list
}

# ---------- 1. 找 Minecraft 目录 ----------
if ($McHome -ne "") {
	if (-not (Test-Path (Join-Path $McHome "versions"))) {
		throw "指定的 Minecraft 目录不对（没有 versions 子目录）：$McHome"
	}

	Write-Host ("Minecraft 目录（手动指定）: " + $McHome)
} else {
	$candidates = @(
		(Join-Path $env:APPDATA ".minecraft"),
		(Join-Path $env:USERPROFILE ".minecraft"),
		"D:\PCL\.minecraft",
		"C:\PCL\.minecraft",
		"E:\PCL\.minecraft",
		"D:\MC\.minecraft",
		"C:\MC\.minecraft",
		"D:\.minecraft",
		"E:\.minecraft"
	)

	$best = $null
	$bestScore = -1

	foreach ($candidate in ($candidates | Select-Object -Unique)) {
		if (-not (Test-Path $candidate)) { continue }

		$versions = Get-SupportedVersions $candidate

		if ($versions.Count -eq 0) { continue }

		# 能直接编译的（有 fabric-api）优先，其次是版本数量
		$buildable = @($versions | Where-Object { $_.HasApi }).Count
		$score = $buildable * 100 + $versions.Count

		if ($score -gt $bestScore) {
			$bestScore = $score
			$best = $candidate
		}
	}

	if ($best -eq $null) {
		throw ("找不到装有支持版本的 Minecraft 目录（支持: " + ($supported -join ", ") + "）。请用 -McHome 指定。")
	}

	$McHome = $best
	Write-Host ("Minecraft 目录: " + $McHome)
}

# ---------- 2. 找 JDK（需要 javac，且版本 >= 25） ----------
function Get-JavacVersion([string]$bin) {
	try {
		$text = ((& (Join-Path $bin "javac.exe") -version 2>&1) | Out-String)
		$match = [regex]::Match($text, "javac\s+(\d+)")

		if ($match.Success) { return [int]$match.Groups[1].Value }
	} catch {
		# 版本读不出来就当没有
	}

	return 0
}

$javaBin = ""

if ($Jdk -ne "") {
	if (Test-Path (Join-Path $Jdk "bin\javac.exe")) {
		$javaBin = Join-Path $Jdk "bin"
	} elseif (Test-Path (Join-Path $Jdk "javac.exe")) {
		$javaBin = $Jdk
	} else {
		throw "指定的 JDK 目录里没有 javac.exe：$Jdk"
	}
}

$jdkCandidates = @()

if ($javaBin -eq "" -and $env:JAVA_HOME) { $jdkCandidates += (Join-Path $env:JAVA_HOME "bin") }

foreach ($pattern in @(
		"C:\Program Files\Microsoft\jdk-*",
		"C:\Program Files\Java\jdk-*",
		"C:\Program Files\Eclipse Adoptium\jdk-*",
		"C:\Program Files\Zulu\zulu-*",
		"D:\Program Files\Microsoft\jdk-*"
	)) {
	foreach ($dir in (Get-ChildItem $pattern -Directory -ErrorAction SilentlyContinue)) {
		$jdkCandidates += (Join-Path $dir.FullName "bin")
	}
}

$whereJavac = (Get-Command javac.exe -ErrorAction SilentlyContinue)

if ($whereJavac) { $jdkCandidates += (Split-Path $whereJavac.Source -Parent) }

if ($javaBin -eq "") {
	foreach ($candidate in $jdkCandidates) {
		if (-not (Test-Path (Join-Path $candidate "javac.exe"))) { continue }

		if ((Get-JavacVersion $candidate) -ge 25) {
			$javaBin = $candidate
			break
		}
	}
}

if ($javaBin -eq "") {
	throw "找不到 JDK 25+。请装一个 JDK 25（例如 https://adoptium.net），或用 -Jdk 参数指定。"
}

Write-Host ("JDK: " + $javaBin)

# ---------- 3. 选出要构建的版本 ----------
$installed = Get-SupportedVersions $McHome

if ($installed.Count -eq 0) {
	throw ("这个游戏目录里没有我们支持的版本。支持: " + ($supported -join ", "))
}

if ($Version -ne "") {
	$targets = @($installed | Where-Object { $_.Name -eq $Version -or $_.Tag -eq $Version -or $_.Name -like ($Version + "*") })

	if ($targets.Count -eq 0) {
		throw ("找不到版本 $Version。已安装且支持的: " + (($installed | ForEach-Object { $_.Name }) -join ", "))
	}
} elseif ($All) {
	$targets = @($installed | Sort-Object Sort)
} else {
	$targets = @($installed | Sort-Object Sort | Select-Object -Last 1)
	Write-Host ("未指定 -Version / -All，默认只构建最新的: " + $targets[0].Name)
}

# ---------- 4. 逐个构建 ----------
$modVersion = "0.0.0"
$props = Join-Path $projectRoot "gradle.properties"

if (Test-Path $props) {
	foreach ($line in Get-Content $props -Encoding UTF8) {
		if ($line -match '^\s*version\s*=\s*(.+)$') { $modVersion = $Matches[1].Trim() }
	}
}

$results = @()

Add-Type -AssemblyName System.IO.Compression.FileSystem

foreach ($target in $targets) {
	$tag = $target.Tag
	$versionDir = $target.Dir

	Write-Host ""
	Write-Host ("===== " + $target.Name + "（compat: " + $tag + "）")

	if (-not $target.HasApi) {
		Write-Host "  [跳过] mods 里没有 fabric-api-*.jar，无法编译"
		$results += [pscustomobject]@{ Version = $target.Name; Ok = $true; Note = "跳过（没有 fabric-api）" }
		continue
	}

	# 4.1 classpath：游戏本体 + 版本 json 里列出的库
	$cp = New-Object System.Collections.Generic.List[string]
	$cp.Add($target.Jar)

	$json = Get-Content (Join-Path $versionDir ($target.Name + ".json")) -Raw | ConvertFrom-Json

	foreach ($lib in $json.libraries) {
		$rel = $null

		if ($lib.downloads -ne $null -and $lib.downloads.artifact -ne $null) {
			$rel = $lib.downloads.artifact.path
		} else {
			$p = $lib.name -split ":"

			if ($p.Length -ge 3) {
				$rel = ($p[0] -replace '\.', '\') + "\" + $p[1] + "\" + $p[2] + "\" + $p[1] + "-" + $p[2] + ".jar"
			}
		}

		if ($rel -eq $null) { continue }

		$full = Join-Path $McHome ("libraries\" + $rel)

		if (Test-Path $full) { $cp.Add($full) }
	}

	# 4.2 Fabric API 是"套娃"jar，得把里面的模块解出来才能当编译依赖
	$modulesDir = Join-Path $projectRoot ("build\fabric-api-modules-" + $tag)

	if (Test-Path $modulesDir) { Remove-Item $modulesDir -Recurse -Force }
	New-Item -ItemType Directory -Force -Path $modulesDir | Out-Null

	foreach ($apiJar in (Get-ChildItem (Join-Path $versionDir "mods\fabric-api-*.jar"))) {
		$zip = [System.IO.Compression.ZipFile]::OpenRead($apiJar.FullName)

		try {
			foreach ($entry in $zip.Entries) {
				if ($entry.FullName -like "META-INF/jars/*.jar") {
					$targetFile = Join-Path $modulesDir ([System.IO.Path]::GetFileName($entry.FullName))
					[System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $targetFile, $true)
				}
			}
		} finally {
			$zip.Dispose()
		}
	}

	foreach ($f in Get-ChildItem $modulesDir -Filter *.jar) { $cp.Add($f.FullName) }

	# 4.3 编译
	$outDir = Join-Path $projectRoot ("build\classes-" + $tag)

	if (Test-Path $outDir) { Remove-Item $outDir -Recurse -Force }
	New-Item -ItemType Directory -Force -Path $outDir | Out-Null

	$sources = @()
	$sources += (Get-ChildItem (Join-Path $projectRoot "src\main\java") -Recurse -Filter *.java | ForEach-Object { $_.FullName })
	$sources += (Get-ChildItem (Join-Path $projectRoot "src\client\java") -Recurse -Filter *.java | ForEach-Object { $_.FullName })

	$compatJava = Join-Path (Join-Path $compatRoot $tag) "java"
	$sources += (Get-ChildItem $compatJava -Recurse -Filter *.java | ForEach-Object { $_.FullName })

	Write-Host ("  编译 " + $sources.Count + " 个 java 文件……")

	& (Join-Path $javaBin "javac.exe") -encoding UTF-8 -Xlint:-options --release 25 -d $outDir -classpath ($cp -join ';') $sources

	if ($LASTEXITCODE -ne 0) {
		Write-Host "  [失败] 编译报错"
		$results += [pscustomobject]@{ Version = $target.Name; Ok = $false; Note = "编译失败" }
		continue
	}

	# 4.4 资源
	foreach ($res in @((Join-Path $projectRoot "src\main\resources"), (Join-Path $projectRoot "src\client\resources"))) {
		if (Test-Path $res) {
			Copy-Item (Join-Path $res "*") $outDir -Recurse -Force
		}
	}

	# 4.5 fabric.mod.json 里的占位符
	$modJson = Join-Path $outDir "fabric.mod.json"

	if (Test-Path $modJson) {
		$text = Get-Content $modJson -Raw -Encoding UTF8
		$text = $text.Replace('${version}', $modVersion)
		$text = $text.Replace('${minecraft}', ('~' + $tag))
		[System.IO.File]::WriteAllText($modJson, $text, (New-Object System.Text.UTF8Encoding($false)))
	}

	# 4.6 打包
	$jarOut = Join-Path $projectRoot ("build\livephoto-" + $modVersion + "-" + $tag + ".jar")

	if (Test-Path $jarOut) { Remove-Item $jarOut -Force }

	& (Join-Path $javaBin "jar.exe") --create --file $jarOut -C $outDir .

	if ($LASTEXITCODE -ne 0) {
		Write-Host "  [失败] 打包报错"
		$results += [pscustomobject]@{ Version = $target.Name; Ok = $false; Note = "打包失败" }
		continue
	}

	$size = [int]((Get-Item $jarOut).Length / 1KB)
	Write-Host ("  产物: " + $jarOut + "  (" + $size + " KB)")

	# 4.7 部署
	if ($Deploy) {
		$modsDir = Join-Path $versionDir "mods"
		New-Item -ItemType Directory -Force -Path $modsDir | Out-Null

		$locked = $false

		Get-ChildItem $modsDir -Filter "livephoto-*.jar" -ErrorAction SilentlyContinue | ForEach-Object {
			try {
				Remove-Item $_.FullName -Force
			} catch {
				$locked = $true
			}
		}

		if ($locked) {
			Write-Host "  [失败] Minecraft 正开着，旧 jar 删不掉——请完全退出游戏后重试"
			$results += [pscustomobject]@{ Version = $target.Name; Ok = $false; Note = "游戏占用中" }
			continue
		}

		Copy-Item $jarOut $modsDir -Force
		Write-Host ("  已部署到 " + $modsDir)
	}

	$note = if ($Deploy) { "已部署" } else { "已构建" }
	$results += [pscustomobject]@{ Version = $target.Name; Ok = $true; Note = $note }
}

# 部署时默认把 ffmpeg 配好 —— 这个模组的核心就是动态照片，缺了它等于没装完整
$ffmpegOk = $null

if ($Deploy -and -not $SkipFfmpeg) {
	Write-Host ""
	Write-Host "===== 配置 ffmpeg（动态照片必需）"

	$ffmpegArgs = @("-McHome", $McHome)

	if ($FfmpegPath -ne "") {
		$ffmpegArgs += @("-FfmpegPath", $FfmpegPath)
	}

	& powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot "install-ffmpeg.ps1") @ffmpegArgs

	$ffmpegOk = ($LASTEXITCODE -eq 0)
}

# ---------- 5. 汇总 ----------
Write-Host ""
Write-Host "===== 结果"

foreach ($row in $results) {
	$mark = if ($row.Ok) { "OK  " } else { "FAIL" }
	Write-Host ("  [" + $mark + "] " + $row.Version.PadRight(24) + $row.Note)
}

if ($ffmpegOk -eq $true) {
	Write-Host ("  [OK  ] " + "ffmpeg".PadRight(24) + "已配好")
} elseif ($ffmpegOk -eq $false) {
	Write-Host ("  [FAIL] " + "ffmpeg".PadRight(24) + "未就绪 —— 动态照片无法生成") -ForegroundColor Yellow
	Write-Host "          可以重跑，或手动装：https://www.gyan.dev/ffmpeg/builds/" -ForegroundColor Yellow
}

if (@($results | Where-Object { -not $_.Ok }).Count -gt 0) {
	exit 1
}

# ffmpeg 没配好也算部署失败：这个模组没有它就是半残的
if ($ffmpegOk -eq $false) {
	exit 1
}

exit 0
