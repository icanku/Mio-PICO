@echo off
setlocal
pushd "%~dp0" || exit /b 1
where node.exe >nul 2>nul
if errorlevel 1 (
  echo Node.js 24 is required.
  pause
  exit /b 1
)
node.exe server.cjs --local-ui "%~1"
if errorlevel 1 pause
popd
