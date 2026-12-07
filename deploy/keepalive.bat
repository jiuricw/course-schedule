@echo off
rem Course table keep-alive. ASCII only on purpose:
rem cmd.exe reads .bat with the OEM codepage, so non-ASCII text breaks parsing.
cd /d "%~dp0.."
:loop
python app.py --public --token-file tunnel_token.txt
ping -n 6 127.0.0.1 >nul
goto loop
