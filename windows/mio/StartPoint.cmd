@echo off
setlocal
pushd "%~dp0" || exit /b 1
where node.exe >nul 2>nul
if errorlevel 1 (
  echo Please install Node.js 24.
  pause
  exit /b 1
)
node.exe screen\start.cjs
if errorlevel 1 pause
popd
