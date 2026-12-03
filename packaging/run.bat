@echo off
setlocal
cd /d "%~dp0"
set "PATH=%~dp0bin;%PATH%"

if not exist "%~dp0python\python.exe" (
  echo Python runtime tidak ditemukan. Ekstrak ulang arsip ClipTool.
  pause
  exit /b 1
)

start "ClipTool server" /min "%~dp0python\python.exe" -m uvicorn app:app --host 127.0.0.1 --port 8765
powershell -NoProfile -Command "$u='http://127.0.0.1:8765/'; for($i=0;$i -lt 60;$i++){try{Invoke-WebRequest -UseBasicParsing -Uri $u -TimeoutSec 1 | Out-Null; Start-Process $u; exit}catch{Start-Sleep -Milliseconds 500}}"
exit /b 0
