@echo off
chcp 65001 >nul
cd /d "%~dp0"
title 课程表 · 公开多用户模式

where python >nul 2>nul
if errorlevel 1 (
    echo   没有找到 Python，请先安装 Python 3.8+。
    pause & exit /b 1
)

if not exist tunnel_token.txt (
    python -c "import secrets;print(secrets.token_urlsafe(18))" > tunnel_token.txt
)
set /p TOKEN=<tunnel_token.txt

echo.
echo   ============================================================
echo     公开多用户模式（服务器不保存任何人的课表或密码）
echo.
echo     访问口令 : %TOKEN%
echo     本机打开 : http://127.0.0.1:8765/?token=%TOKEN%
echo   ============================================================
echo.
echo   注意：这个模式给「多个同学各自导入」用，
echo   每个人的课表存在他自己浏览器里，互相看不到。
echo.

python app.py --public --token-file tunnel_token.txt

echo.
echo   服务已停止。
pause
