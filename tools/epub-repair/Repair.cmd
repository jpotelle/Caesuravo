@echo off
setlocal
title Caesuravo EPUB Repair
echo Caesuravo EPUB Repair
echo Select your Abogen EPUB files. Leave their matching audio files beside them.
echo.
where uv.exe >nul 2>&1
if errorlevel 1 (
    echo Cannot find uv. Install astral-sh.uv with WinGet and reopen this launcher.
    pause
    exit /b 1
)
uv.exe run --project "%~dp0." --locked --python 3.12 epub-repair %*
set "RESULT=%ERRORLEVEL%"
echo.
pause
exit /b %RESULT%
