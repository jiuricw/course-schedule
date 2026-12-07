#!/usr/bin/env bash
# 课程表 · 公开多用户模式 一键部署
#
#   sudo bash deploy/deploy_public.sh
#
# 与 deploy.sh 的区别：
#   本脚本用 --public 启动，服务器只做「登录 → 抓课表 → 返回」的中转。
#   不建账号、不存密码、不落库、不记日志。
#   每个访客的课表存在他自己的浏览器里，彼此看不到。
#
# 适合：想让同学也能导入他们自己的课表。

set -euo pipefail

APP_DIR="/opt/course-table"
SERVICE="course-table-public"
PORT="${PORT:-8765}"
SRC_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if [ "$(id -u)" -ne 0 ]; then
    echo "请用 root 或 sudo 运行： sudo bash deploy/deploy_public.sh"
    exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
    echo "没有 python3，先装：apt update && apt install -y python3"
    exit 1
fi

echo "==> 安装到 $APP_DIR"
mkdir -p "$APP_DIR"
cp -r "$SRC_DIR/app.py" "$SRC_DIR/zf.py" "$APP_DIR"/
cp -r "$SRC_DIR/web" "$APP_DIR"/
mkdir -p "$APP_DIR/data"

if [ ! -f "$APP_DIR/tunnel_token.txt" ]; then
    python3 -c "import secrets;print(secrets.token_urlsafe(18))" > "$APP_DIR/tunnel_token.txt"
    echo "==> 已生成访问口令"
else
    echo "==> 复用已有口令"
fi

# 如果之前装过个人模式的同名服务，先停掉避免抢端口
if systemctl list-unit-files | grep -q '^course-table\.service'; then
    systemctl stop course-table 2>/dev/null || true
    systemctl disable course-table 2>/dev/null || true
    echo "==> 已停用旧的 course-table 服务"
fi

echo "==> 注册 systemd 服务"
cat > "/etc/systemd/system/${SERVICE}.service" <<EOF
[Unit]
Description=Course Table (public multi-user, stateless)
After=network.target

[Service]
Type=simple
WorkingDirectory=${APP_DIR}
Environment=PORT=${PORT}
Environment=PYTHONUNBUFFERED=1
ExecStart=/usr/bin/python3 ${APP_DIR}/app.py --public --token-file ${APP_DIR}/tunnel_token.txt
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable "$SERVICE" >/dev/null 2>&1 || true
systemctl restart "$SERVICE"

sleep 1
if ! systemctl is-active --quiet "$SERVICE"; then
    echo "启动失败："
    journalctl -u "$SERVICE" -n 30 --no-pager
    exit 1
fi

TOKEN="$(cat "$APP_DIR/tunnel_token.txt")"
IP="$(curl -s --max-time 8 https://api.ipify.org || echo '你的服务器IP')"

cat <<EOF

============================================================
  公开模式部署完成

  分享给同学的地址：
    http://$IP:${PORT}/?token=$TOKEN

  服务器上不保存任何人的课表或密码：
    · 密码只在内存里用一次，抓完立刻丢弃
    · 每个同学的课表存在他自己的手机/浏览器里
    · 同一 IP 每 10 分钟最多导入 5 次

  请确认云控制台「防火墙 / 安全组」放行了 ${PORT} 端口

  常用命令：
    查看状态  systemctl status ${SERVICE}
    看日志    journalctl -u ${SERVICE} -f
    重启      systemctl restart ${SERVICE}
============================================================
EOF
