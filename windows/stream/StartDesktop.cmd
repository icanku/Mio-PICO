@echo off
setlocal
cd /d "%~dp0"
set "JDK=%JAVA_HOME%"
for /d %%D in ("%USERPROFILE%\.pico\tools\corretto21\jdk*") do set "JDK=%%~fD"
if not exist "%JDK%\bin\java.exe" (
  echo Java 21 JDK required. Set JAVA_HOME and try again.
  pause
  exit /b 1
)
"%JDK%\bin\java.exe" -Dfile.encoding=UTF-8 MioDesktop.java
if errorlevel 1 pause
