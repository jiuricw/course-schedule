@echo off
chcp 65001 >nul
cd /d "%~dp0"
title 导出离线课表

where python >nul 2>nul
if errorlevel 1 (
    echo   没有找到 Python，请先安装 Python 3.8+。
    pause & exit /b 1
)

python export_single.py

echo.
echo   文件就在这个文件夹里：课程表-离线版.html
echo   发到微信「文件传输助手」，手机上用浏览器打开即可。
echo.
start "" explorer /select,"%~dp0课程表-离线版.html"
pause
