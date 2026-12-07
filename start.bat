@echo off
chcp 65001 >nul
cd /d "%~dp0"
title 课程表服务

where python >nul 2>nul
if errorlevel 1 (
    echo.
    echo   没有找到 Python。
    echo   请先安装 Python 3.8 或更高版本：https://www.python.org/downloads/
    echo   安装时记得勾选 "Add Python to PATH"。
    echo.
    pause
    exit /b 1
)

echo.
echo   正在启动课程表服务，稍后会自动打开浏览器...
echo   关闭这个黑窗口就代表停止服务。
echo.

start "" /min cmd /c "timeout /t 2 >nul && start http://127.0.0.1:8765"

python app.py

echo.
echo   服务已停止。
pause
