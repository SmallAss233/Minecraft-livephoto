# 初始化 / 更新 git 仓库，并（可选）推送到 GitHub
#
# 用法：
#   # 第一次：在 GitHub 建好空仓库后，把地址给它
#   powershell -ExecutionPolicy Bypass -File tools\publish.ps1 -Repo "https://github.com/你的名字/livephoto.git"
#
#   # 之后每次更新：不加 -Repo 也行（会用已经设好的 remote）
#   powershell -ExecutionPolicy Bypass -File tools\publish.ps1
#
# 它会自己找 git：优先 PATH，其次仓库旁边的便携版 _tools\PortableGit，再其次常见安装目录。
# 没有远端时只做「建本地仓库 + 提交」，并提示下一步。

param(
	[string]$Repo = "",
	[string]$Message = ""
)

# ---- 提交身份（想换就改这里）----
$AuthorName = "SmallAss233"
$AuthorEmail = "91376979+SmallAss233@users.noreply.github.com"
$CommitterName = "Live Photo"
$CommitterEmail = "livephoto@localhost"
$CoAuthor = "Co-authored-by: DeepSeek Harness <noreply@deepseek.com>"

$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot

# ---------- 找 git ----------
function Find-Git {
	$candidates = @()

	$where = (Get-Command git.exe -ErrorAction SilentlyContinue)
	if ($where) { $candidates += $where.Source }

	$candidates += (Join-Path $projectRoot "..\_tools\PortableGit\cmd\git.exe")
	$candidates += (Join-Path $projectRoot "..\..\_tools\PortableGit\cmd\git.exe")
	$candidates += "C:\Program Files\Git\cmd\git.exe"
	$candidates += "C:\Program Files (x86)\Git\cmd\git.exe"
	$candidates += (Join-Path $env:LOCALAPPDATA "Programs\Git\cmd\git.exe")
	$candidates += (Join-Path $env:USERPROFILE "scoop\shims\git.exe")

	foreach ($candidate in $candidates) {
		if ([string]::IsNullOrWhiteSpace($candidate)) { continue }
		if (Test-Path $candidate) { return $candidate }
	}

	return $null
}

$gitExe = Find-Git

if (-not $gitExe) {
	throw "没找到 git。装一个 Git（https://git-scm.com/download/win），或者把便携版解压到 _tools\PortableGit。"
}

Write-Host ("git: " + $gitExe + "  (" + (& $gitExe --version) + ")")

# ---- 环境适配：非交互终端里 GCM 需要可写的 TEMP 和全局配置 ----
$tmpDir = Join-Path $projectRoot "build\git-tmp"
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null
$env:TEMP = $tmpDir
$env:TMP = $tmpDir

if (-not $env:GIT_CONFIG_GLOBAL) {
	$globalCfg = Join-Path $projectRoot "build\gitconfig"
	if (-not (Test-Path $globalCfg)) { New-Item -ItemType File -Path $globalCfg -Force | Out-Null }
	$env:GIT_CONFIG_GLOBAL = $globalCfg
}

# 有些网络会拦证书吊销检查/证书链，这里沿用仓库里已配好的 openssl + CA 包
$caBundle = Join-Path $projectRoot "..\_tools\ca-bundle.pem"
if (Test-Path $caBundle) {
	& $gitExe -C $projectRoot config http.sslBackend openssl | Out-Null
	& $gitExe -C $projectRoot config http.sslcainfo (Resolve-Path $caBundle).Path | Out-Null
}

Push-Location $projectRoot

try {
	if (-not (Test-Path ".git")) {
		& $gitExe init | Out-Null
		& $gitExe branch -M main | Out-Null
		Write-Host "已初始化 git 仓库"
	}

	if ($Repo -ne "") {
		$existing = (& $gitExe remote)

		if ($existing -notcontains "origin") {
			& $gitExe remote add origin $Repo | Out-Null
			Write-Host ("已设置远端: " + $Repo)
		} else {
			& $gitExe remote set-url origin $Repo | Out-Null
			Write-Host ("已更新远端: " + $Repo)
		}
	}

	& $gitExe add -A

	$status = (& $gitExe status --porcelain)

	if ($status) {
		if ($Message -eq "") {
			$Message = "更新 " + (Get-Date -Format "yyyy-MM-dd HH:mm")
		}

		# 共同作者只在正文里加一次
		if ($Message -notmatch "Co-authored-by") {
			$Message = $Message.TrimEnd() + "`n`n" + $CoAuthor
		}

		$env:GIT_AUTHOR_NAME = $AuthorName
		$env:GIT_AUTHOR_EMAIL = $AuthorEmail
		$env:GIT_COMMITTER_NAME = $CommitterName
		$env:GIT_COMMITTER_EMAIL = $CommitterEmail

		& $gitExe commit -m $Message | Out-Null
		Write-Host ("已提交: " + $Message)
	} else {
		Write-Host "没有新的改动需要提交"
	}

	$hasRemote = @(& $gitExe remote) -contains "origin"

	if ($hasRemote) {
		Write-Host "推送到远端……"
		& $gitExe push -u origin main

		if ($LASTEXITCODE -ne 0) {
			Write-Host "[失败] 推送失败 —— 通常是没登录 GitHub。" -ForegroundColor Yellow
			Write-Host "        在终端里执行一次 git push，按提示登录（或用 Personal Access Token）。" -ForegroundColor Yellow
			exit 1
		}

		Write-Host "已推送"
	} else {
		Write-Host ""
		Write-Host "本地仓库已就绪，但还没有远端。下一步：" -ForegroundColor Cyan
		Write-Host "  1. 在 GitHub 网页上 New repository（不要勾 README / .gitignore）" -ForegroundColor Cyan
		Write-Host "  2. 再跑一次并带上地址：" -ForegroundColor Cyan
		Write-Host "     powershell -File tools\publish.ps1 -Repo `"https://github.com/你的名字/livephoto.git`"" -ForegroundColor Cyan
	}
} finally {
	Pop-Location
}

exit 0
