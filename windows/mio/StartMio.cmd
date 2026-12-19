@echo off
setlocal
pushd "%~dp0" || exit /b 1
node.exe screen\start.cjs --talk
if errorlevel 1 pause
popd
