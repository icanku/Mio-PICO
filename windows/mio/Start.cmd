@echo off
setlocal
chcp 65001 >nul
pushd "%~dp0" || exit /b 1
where node.exe >nul 2>nul
if errorlevel 1 (
  echo 请先安装 Node.js 24，重新打开此文件。
  pause
  exit /b 1
)
node.exe server.cjs --lan
if errorlevel 1 pause
popd
