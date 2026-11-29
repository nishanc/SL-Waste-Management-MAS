@echo off
rem Double-click or call from cmd: runs run.ps1 without changing the PowerShell execution policy.
rem Examples:  run.cmd            (dashboard)
rem            run.cmd build
rem            run.cmd headless -AppArgs "--preset C"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" %*
exit /b %ERRORLEVEL%
