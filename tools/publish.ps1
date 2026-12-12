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

		& $gitExe -c user.name="Live Photo" -c user.email="livephoto@users.noreply.github.com" commit -m $Message | Out-Null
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
