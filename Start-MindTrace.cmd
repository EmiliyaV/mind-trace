@echo off
cd /d "%~dp0"
if exist ".progress\bundle\Start.cmd" (
  call ".progress\bundle\Start.cmd"
  exit /b
)
if not exist "home-server\laptop\server.txt" (
  echo Set the REDMI DNS name in home-server\laptop\server.txt
  pause
  exit /b 1
)
set /p MINDTRACE_SERVER=<"home-server\laptop\server.txt"
call gradlew.bat -p client run "-PmindTraceApi=https://%MINDTRACE_SERVER%"
if errorlevel 1 pause
