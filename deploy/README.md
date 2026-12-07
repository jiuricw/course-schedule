# 部署到云服务器

目标：**手机在任何网络下都能打开课表，不用开电脑、不用管隧道过期。**

架构上做了一个重要取舍：

```
家里电脑（能上网的任意一台）
    │  python app.py          ← 导入课表，密码只在这里
    │  python push_data.py    ← 把「课表 JSON」推上去（不含密码）
    ▼
云服务器（--no-import 启动）
    │  只展示课表，登录接口直接返回 403
    ▼
手机 / 任何设备
```

**云主机永远拿不到你的学号密码**，即使服务器被入侵也一样。

---

## 一、买一台

| 项目 | 建议 |
|---|---|
| 厂商 | 阿里云 / 腾讯云，哪个学生优惠便宜买哪个 |
| 配置 | 2 核 2G 足够（这程序内存占用不到 50 MB） |
| 系统 | Ubuntu 22.04 或 24.04（自带 Python 3.10+） |
| 价格 | 学生机一般 9.9–12 元/月 |

便宜的 1 核 1G 也能跑，但偶尔编译/更新会卡。

## 二、要不要备案？

**不用。** 只要满足这两条：

- 用 **IP 直接访问**，不绑域名
- 用 **非 80/443 端口**，比如默认的 `8765`

在中国大陆，备案是针对「域名 + 80/443 端口」的。用 `http://1.2.3.4:8765` 访问不需要任何备案。

以后想要域名和 https，再考虑备案。

## 三、把文件传上去

在你自己电脑上，进到项目文件夹，用 `scp` 传：

```bash
scp -r . root@你的服务器IP:/opt/course-table-src
```

Windows 自带 `scp`（和 `ssh` 一起的）。也可以：

- 用 WinSCP / FileZilla 这类图形工具拖上去
- 或者先推到 Gitee 私有仓库，服务器上 `git clone`

**不要传 `data/` 目录**——那里面有你的学号。`deploy.sh` 也不会自动拷它。

## 四、一键部署

SSH 登进服务器：

```bash
ssh root@你的服务器IP
cd /opt/course-table-src
sudo bash deploy/deploy.sh
```

脚本会打印：

```
============================================================
  部署完成

  访问口令 : xxxxxxxxxxxxxxxxxxxxxxxx
  手机打开 : http://1.2.3.4:8765/?token=xxxxxxxxxxxxxxxxxxxxxxxx
============================================================
```

**口令记下来**，你也可以随时在服务器上看：`cat /opt/course-table/tunnel_token.txt`

## 五、别忘了放行端口

这一步漏了会表现为「浏览器一直转圈，像被墙了一样」。

去云控制台 → 你的实例 → **安全组 / 防火墙** → 入方向 → 添加规则：

- 协议：TCP
- 端口：`8765`
- 来源：`0.0.0.0/0`

如果服务器上还开了 ufw / firewalld，也要放行：

```bash
# Ubuntu 开了 ufw 的话
ufw allow 8765/tcp
```

## 六、第一次把课表推上去

回到**自己的电脑**，确保本地已经导入过课表：

```bash
python app.py            # 打开 http://127.0.0.1:8765 导入一次
# Ctrl+C 关掉

python push_data.py --server http://你的服务器IP:8765 --token 你的口令
```

看到 `课表推送成功` 就成了。也可以把配置写进 `cloud.json`，以后只敲 `python push_data.py`：

```json
{"server": "http://1.2.3.4:8765", "token": "xxxxxxxxxxxxxxxxxxxxxxxx"}
```

然后手机打开那个地址。

## 七、以后课表变了怎么办

调课、换学期，重复第六步就行：

1. 本地 `python app.py` 重新导入
2. `python push_data.py`

云上服务不用重启，数据文件直接覆盖。

---

## 常用运维命令

```bash
systemctl status course-table     # 看是否在跑
journalctl -u course-table -f     # 实时日志
systemctl restart course-table    # 重启
systemctl stop course-table       # 停止
```

服务器重启后服务会自动起来，不用手动管。

---

## 安全清单

部署完对照一下：

- [ ] 云端是 `--no-import` 启动（`deploy.sh` 已默认，可 `ps aux | grep app.py` 确认）
- [ ] 从公网访问 `/api/zf/login` 返回 403
- [ ] 不带 `?token=` 访问接口返回 401
- [ ] `data/` 目录没被传上去，云端 `settings.json` 里没有 `username` 字段
- [ ] 口令没发到群里

自测两条命令：

```bash
# 应返回 403（云端不接收密码）
curl -s -X POST "http://你的IP:8765/api/zf/login" -H 'Content-Type: application/json' -d '{}'

# 应返回 401（没口令）
curl -s "http://你的IP:8765/api/timetable"
```

---

## 成本与提醒

- 学生机通常**首年优惠、次年涨价**，买的时候看清续费价格
- 记得开**自动续费提醒**，到期停机课表就打不开了
- 如果你只是自己看课表，一个月十块钱其实不太值——**导出一个离线 HTML 文件**放手机里，效果一样且免费。云服务器适合「想随时看到最新数据、或想分享给同学看」的场景。
