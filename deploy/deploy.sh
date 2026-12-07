#!/usr/bin/env bash
# 课程表 · 云服务器一键部署
#
# 用法（先把这个项目文件夹整个传到服务器，再运行）：
#   sudo bash deploy/deploy.sh
#
# 做的事：
#   1. 把程序装到 /opt/course-table
#   2. 生成访问口令（已存在则复用）
#   3. 注册 systemd 服务，开机自启、崩溃自动重启
#   4. 打印访问地址
#
# 注意：服务以 --no-import 启动，云端永远接触不到你的教务系统密码。

set -euo pipefail

APP_DIR="/opt/course-table"
SERVICE="course-table"
PORT="${PORT:-8765}"
SRC_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if [ "$(id -u)" -ne 0 ]; then
    echo "请用 root 或 sudo 运行： sudo bash deploy/deploy.sh"
    exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
    echo "没有找到 python3，先装："
    echo "  Ubuntu/Debian : apt update && apt install -y python3"
    echo "  CentOS/RHEL   : yum install -y python3"
    exit 1
fi

echo "==> 安装到 $APP_DIR"
mkdir -p "$APP_DIR"
cp -r "$SRC_DIR/app.py" "$SRC_DIR/zf.py" "$SRC_DIR/push_data.py" "$APP_DIR"/
cp -r "$SRC_DIR/web" "$APP_DIR"/
mkdir -p "$APP_DIR/data"

if [ ! -f "$APP_DIR/tunnel_token.txt" ]; then
    python3 -c "import secrets;print(secrets.token_urlsafe(18))" > "$APP_DIR/tunnel_token.txt"
    echo "==> 已生成访问口令"
else
    echo "==> 复用已有口令"
fi

echo "==> 注册 systemd 服务"
cat > "/etc/systemd/system/${SERVICE}.service" <<EOF
[Unit]
Description=Course Table (read-only)
After=network.target

[Service]
Type=simple
WorkingDirectory=${APP_DIR}
Environment=PORT=${PORT}
Environment=PYTHONUNBUFFERED=1
ExecStart=/usr/bin/python3 ${APP_DIR}/app.py --no-import --token-file ${APP_DIR}/tunnel_token.txt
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
    echo "启动失败，看看日志："
    journalctl -u "$SERVICE" -n 30 --no-pager
    exit 1
fi

TOKEN="$(cat "$APP_DIR/tunnel_token.txt")"
IP="$(curl -s --max-time 8 https://api.ipify.org || curl -s --max-time 8 ifconfig.me || echo '你的服务器IP')"

cat <<EOF

============================================================
  部署完成

  访问口令 : $TOKEN
  手机打开 : http://$IP:${PORT}/?token=$TOKEN

  请确认云控制台的「安全组 / 防火墙」已放行 ${PORT} 端口

  常用命令：
    查看状态   systemctl status ${SERVICE}
    看日志     journalctl -u ${SERVICE} -f
    重启       systemctl restart ${SERVICE}
    停止       systemctl stop ${SERVICE}
============================================================
EOF
