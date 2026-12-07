# -*- coding: utf-8 -*-
"""把本地导入好的课表推送到云服务器。

用法::

    python push_data.py --server http://1.2.3.4:8765 --token 你的口令
    python push_data.py                     # 从 cloud.json 读配置

配置可以写在同目录的 cloud.json::

    {"server": "http://1.2.3.4:8765", "token": "xxxxxxxx"}

推荐流程：
    1. 家里电脑上 python app.py  → 导入课表
    2. python push_data.py       → 推到云服务器
    3. 手机上打开云服务器地址看   → 全天候可用

云服务器用 --no-import 启动，永远接触不到你的教务系统密码。
"""

import json
import os
import sys
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "data")
TIMETABLE = os.path.join(DATA, "timetable.json")
SETTINGS = os.path.join(DATA, "settings.json")
CONF = os.path.join(HERE, "cloud.json")

# 只推送这些字段，学号之类的不上传
SETTINGS_WHITELIST = ("termStart", "periodsPerDay", "xnm", "xqm")


def parse_args() -> dict:
    conf = {}
    if os.path.exists(CONF):
        try:
            with open(CONF, "r", encoding="utf-8") as f:
                conf = json.load(f)
        except (json.JSONDecodeError, OSError) as exc:
            print(f"cloud.json 读取失败：{exc}")

    args = dict(conf)
    argv = sys.argv[1:]
    for i, a in enumerate(argv):
        if a == "--server" and i + 1 < len(argv):
            args["server"] = argv[i + 1]
        elif a == "--token" and i + 1 < len(argv):
            args["token"] = argv[i + 1]
    return args


def post(server: str, path: str, token: str, payload: dict) -> tuple[int, str]:
    url = f"{server.rstrip('/')}{path}"
    if token:
        url += ("&" if "?" in url else "?") + "token=" + urllib.request.quote(token, safe="")
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        url, data=body, method="POST",
        headers={"Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")
    except urllib.error.URLError as e:
        return 0, str(e.reason)
    except Exception as e:
        return 0, str(e)


def main() -> int:
    args = parse_args()
    server = (args.get("server") or "").strip()
    token = (args.get("token") or "").strip()

    if not server:
        print("缺少服务器地址。用法：")
        print("  python push_data.py --server http://1.2.3.4:8765 --token 你的口令")
        print("或者在同目录建 cloud.json：")
        print('  {"server": "http://1.2.3.4:8765", "token": "你的口令"}')
        return 1

    if not os.path.exists(TIMETABLE):
        print("本地还没有课表。先在电脑上运行 python app.py 导入一次。")
        return 1

    with open(TIMETABLE, "r", encoding="utf-8") as f:
        tt = json.load(f)
    courses = tt.get("courses") or []
    if not courses:
        print("本地课表是空的，先导入。")
        return 1

    print(f"目标服务器：{server}")
    print(f"课程数量  ：{len(courses)}")

    # 1) 推课表
    payload = {
        "courses": courses,
        "term": tt.get("term", ""),
        "xnm": tt.get("xnm", ""),
        "xqm": tt.get("xqm", ""),
    }
    code, body = post(server, "/api/timetable", token, payload)
    if code == 200:
        print(f"  课表推送成功：{body}")
    else:
        print(f"  课表推送失败：HTTP {code} {body[:200]}")
        if code == 401:
            print("  → 口令不对，检查 --token 和服务器上的 token 文件是否一致")
        elif code == 403:
            print("  → 服务器没设口令，或只允许本机写入")
        elif code == 0:
            print("  → 连不上服务器，检查 IP、端口、防火墙 / 安全组")
        return 1

    # 2) 推设置（开学日期、每天节数）
    if os.path.exists(SETTINGS):
        with open(SETTINGS, "r", encoding="utf-8") as f:
            st = json.load(f)
        subset = {k: st[k] for k in SETTINGS_WHITELIST if k in st}
        if subset:
            code, body = post(server, "/api/settings", token, subset)
            print(f"  设置推送{'成功' if code == 200 else f'失败 HTTP {code}'}：{body[:160]}")

    print()
    print("完成。手机打开云服务器地址即可：")
    print(f"  {server.rstrip('/')}/?token={token}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
