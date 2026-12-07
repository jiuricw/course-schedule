@echo off
chcp 65001 >nul
cd /d "%~dp0"
title 课程表 · 内网穿透

where python >nul 2>nul
if errorlevel 1 (
    echo   没有找到 Python，请先安装 Python 3.8+。
    pause & exit /b 1
)

rem 第一次运行时生成一个口令，之后一直复用
if not exist tunnel_token.txt (
    python -c "import secrets;print(secrets.token_urlsafe(18))" > tunnel_token.txt
)
set /p TOKEN=<tunnel_token.txt

echo.
echo   ============================================================
echo     访问口令 : %TOKEN%
echo     本机打开 : http://127.0.0.1:8765/?token=%TOKEN%
echo   ============================================================
echo.
echo   正在启动本地服务...
start "课程表-本地服务" /min cmd /c "python app.py --token-file tunnel_token.txt"
timeout /t 3 >nul

if exist cloudflared.exe goto cf

echo   没有 cloudflared.exe，回退到 serveo（约 1 小时后会过期）
echo.
ssh -T -o StrictHostKeyChecking=no -o UserKnownHostsFile=NUL ^
    -o ServerAliveInterval=20 -o TCPKeepAlive=yes ^
    -R 80:localhost:8765 serveo.net
goto done

:cf
echo   正在建立 Cloudflare 通道（不会按小时过期）...
echo   稍等十来秒，下面会打印一个 https://xxx.trycloudflare.com 地址
echo.
echo   拿到地址后这样打开：
echo.
echo       https://xxx.trycloudflare.com/?token=%TOKEN%
echo.
echo   ------------------------------------------------------------
cloudflared.exe tunnel --no-autoupdate --url http://127.0.0.1:8765

:done
echo.
echo   隧道已关闭。
pause
