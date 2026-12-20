<#
.SYNOPSIS
  从你自己的 ZWRT / ImmortalWrt 路由器导出 /www 到 app/src/main/assets/www（本地静态缓存用）。
.EXAMPLE
  .\tools\pull-www.ps1 -RouterHost 192.168.2.1 -User root
#>
param(
    [string]$RouterHost = "192.168.2.1",
    [int]$Port = 22,
    [string]$User = "root",
    [string]$RemotePath = "/www"
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root "app\src\main\assets\www"
$tmp  = Join-Path $env:TEMP ("zwrt-www-" + [guid]::NewGuid().ToString("N") + ".tar.gz")

Write-Host "==> 打包路由器 $RemotePath -> $tmp"
ssh -p $Port "$User@$RouterHost" "tar -czf - -C $RemotePath ." > $tmp
if ($LASTEXITCODE -ne 0 -or !(Test-Path $tmp) -or (Get-Item $tmp).Length -lt 1024) {
    throw "导出失败：请检查 SSH 连通性、账号密码与远程路径"
}

if (Test-Path $dest) { Remove-Item -Recurse -Force $dest }
New-Item -ItemType Directory $dest | Out-Null
Write-Host "==> 解压到 $dest"
tar -xzf $tmp -C $dest
Remove-Item -Force $tmp

# 清理：动态 cgi-bin 不进 APK；主题别名目录由 LocalWebCache 运行时回退
foreach ($p in @("cgi-bin")) {
    $full = Join-Path $dest $p
    if (Test-Path $full) { Remove-Item -Recurse -Force $full }
}
$n = (Get-ChildItem -Recurse -File $dest | Measure-Object).Count
Write-Host "==> 完成：共 $n 个静态文件，重新构建即可启用本地缓存。"