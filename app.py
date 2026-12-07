#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""课程表 · 本地服务端

用法::

    python app.py

启动后：
  * 电脑上打开 http://127.0.0.1:8765  （可以导入课表）
  * 手机上打开 http://<你的局域网IP>:8765  （只能看课表）

安全设计：涉及学号密码的接口（/api/zf/*、/api/settings 写入）只接受来自
127.0.0.1 的请求，手机端即使连上同一个 WiFi 也无法提交密码。
"""

from __future__ import annotations

import base64
import json
import hmac
import mimetypes
import os
import socket
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlsplit

import zf

HERE = os.path.dirname(os.path.abspath(__file__))
WEB_DIR = os.path.join(HERE, "web")
DATA_DIR = os.path.join(HERE, "data")
SETTINGS_FILE = os.path.join(DATA_DIR, "settings.json")
TIMETABLE_FILE = os.path.join(DATA_DIR, "timetable.json")
OCR_PS1 = os.path.join(HERE, "win_ocr.ps1")

PORT = int(os.environ.get("PORT", "8765"))

# 只有把服务暴露到公网时才需要它（内网穿透 / 云服务器）。
# 三种给法，任选其一：
#   1) set ACCESS_TOKEN=你的口令 && python app.py
#   2) python app.py --token 你的口令
#   3) python app.py --token-file tunnel_token.txt
# 启用之后，所有 /api/* 请求都必须带 ?token=你的口令
ACCESS_TOKEN = os.environ.get("ACCESS_TOKEN", "").strip()


def _load_token_from_argv() -> None:
    global ACCESS_TOKEN
    if ACCESS_TOKEN:
        return
    argv = sys.argv[1:]
    for i, arg in enumerate(argv):
        if i + 1 >= len(argv):
            break
        if arg == "--token":
            ACCESS_TOKEN = argv[i + 1].strip()
        elif arg == "--token-file":
            path = argv[i + 1]
            if not os.path.isabs(path):
                path = os.path.join(HERE, path)
            try:
                with open(path, "r", encoding="utf-8") as f:
                    ACCESS_TOKEN = f.read().strip()
            except OSError as exc:
                print(f"读不到口令文件：{exc}", file=sys.stderr)


_load_token_from_argv()

# 云端部署用：禁用教务系统登录接口。
# 这样云主机上永远拿不到你的学号密码，只负责展示已经推送上去的课表。
#   本地（家里）: python app.py                            ← 能导入
#   云端服务器  : python app.py --no-import --token-file token.txt
NO_IMPORT = "--no-import" in sys.argv

# 公开多用户模式：
#   服务器只做「登录 → 抓课表 → 原样返回」的中转，不保存任何东西——
#   不建账号、不存密码、不落库、不记日志。课表存在每个用户自己的浏览器里。
#   启动方式：python app.py --public --token-file token.txt
PUBLIC = "--public" in sys.argv

# 公开模式的限流：只统计「登录失败」次数，成功的不计入。
# 这样正常反复导入（改密码、重填验证码、换学期）不会被拦，
# 同时还能防止有人拿这个接口暴力试密码。
_IMPORT_WINDOW = 600
_IMPORT_FAIL_LIMIT = int(os.environ.get("IMPORT_FAIL_LIMIT", "8"))
_import_fails: dict[str, list[float]] = {}

SETTINGS_DEFAULT = {
    "baseUrl": "",
    "username": "",
    "xnm": "",
    "xqm": "3",
    "termStart": "",
    "periodsPerDay": 12,
    "periodTimes": [],
}

_write_lock = threading.Lock()
_sessions: dict[str, dict] = {}

# 会话存活时间：密码只在内存里待这么久，之后自动清掉（公开模式尤其重要）
SESSION_TTL = 600


def _purge_sessions() -> None:
    now = time.time()
    for sid in [k for k, v in _sessions.items()
                if now - v.get("created", 0) > SESSION_TTL]:
        _sessions.pop(sid, None)


# --------------------------------------------------------------------------
# 存储
# --------------------------------------------------------------------------
def _read_json(path: str, default):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (FileNotFoundError, json.JSONDecodeError):
        return default


def _write_json(path: str, obj) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with _write_lock:
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(obj, f, ensure_ascii=False, indent=2)
        os.replace(tmp, path)


def load_settings() -> dict:
    saved = _read_json(SETTINGS_FILE, {})
    merged = dict(SETTINGS_DEFAULT)
    if isinstance(saved, dict):
        merged.update({k: v for k, v in saved.items() if k in SETTINGS_DEFAULT})
    return merged


# --------------------------------------------------------------------------
# 截图 OCR
# --------------------------------------------------------------------------
def ocr_screenshot(image_path: str) -> dict:
    """调用 Windows 内置中文 OCR，把课表截图还原成课程。

    失败时返回 {"ok": False, "reason": ..., "message": ...}，
    前端会把 message 直接展示出来，便于定位。
    """
    try:
        import ocr_extract
    except Exception as exc:                      # noqa: BLE001
        return {"ok": False, "reason": "no_module",
                "message": "缺少 ocr_extract.py：%s" % exc}

    if not os.path.exists(OCR_PS1):
        return {"ok": False, "reason": "no_engine", "message": "缺少 win_ocr.ps1"}

    # OCR 脚本从 stdout 输出 "B64:<base64>"：纯 ASCII，不受中文系统
    # 控制台代码页(GBK)影响；直接读中文 stdout 会变乱码。
    try:
        proc = subprocess.run(
            ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
             "-File", OCR_PS1, "-Path", os.path.abspath(image_path)],
            capture_output=True, text=True, timeout=120,
        )
    except Exception as exc:                      # noqa: BLE001
        return {"ok": False, "reason": "ocr_failed", "message": str(exc)}

    if proc.returncode != 0:
        msg = (proc.stderr or proc.stdout or "").strip()
        return {"ok": False, "reason": "ocr_failed",
                "message": (msg[:300] or "OCR 引擎调用失败")}

    raw = ""
    for line in (proc.stdout or "").splitlines():
        line = line.strip()
        if line.startswith("B64:"):
            try:
                raw = base64.b64decode(line[4:]).decode("utf-8")
            except Exception as exc:              # noqa: BLE001
                return {"ok": False, "reason": "ocr_failed",
                        "message": "解码 OCR 结果失败：%s" % exc}
            break

    if not raw:
        msg = (proc.stdout or proc.stderr or "").strip()
        return {"ok": False, "reason": "ocr_failed",
                "message": (msg[:300] or "OCR 没有输出")}

    try:
        payload = json.loads(raw)
    except Exception as exc:                      # noqa: BLE001
        return {"ok": False, "reason": "ocr_failed", "message": str(exc)}

    try:
        return ocr_extract.reconstruct(payload)
    except Exception as exc:                      # noqa: BLE001
        traceback.print_exc()
        return {"ok": False, "reason": "parse_failed", "message": str(exc)}


# --------------------------------------------------------------------------
# HTTP
# --------------------------------------------------------------------------
class Handler(BaseHTTPRequestHandler):
    server_version = "CourseTable/1.0"
    protocol_version = "HTTP/1.1"

    # -- 工具 -------------------------------------------------------------
    def _send(self, code: int, body: bytes, ctype: str = "application/json; charset=utf-8",
              extra: dict | None = None) -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _json(self, code: int, obj) -> None:
        self._send(code, json.dumps(obj, ensure_ascii=False).encode("utf-8"))

    def _error(self, code: int, message: str, **extra) -> None:
        payload = {"ok": False, "error": message}
        payload.update(extra)
        self._json(code, payload)

    def _body_json(self) -> dict:
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            length = 0
        if length <= 0:
            return {}
        raw = self.rfile.read(length)
        try:
            data = json.loads(raw.decode("utf-8"))
            return data if isinstance(data, dict) else {}
        except (json.JSONDecodeError, UnicodeDecodeError):
            return {}

    def _is_local(self) -> bool:
        host = (self.client_address[0] or "").split("%")[0]
        return host in ("127.0.0.1", "::1", "::ffff:127.0.0.1", "localhost")

    def _require_local(self) -> bool:
        if self._is_local():
            return True
        self._error(403, "这个操作只能在运行服务的电脑上完成（学号和密码不会经过局域网）")
        return False

    def _token_ok(self) -> bool:
        """配置了 ACCESS_TOKEN 时，所有 /api/* 都必须带正确口令。"""
        if not ACCESS_TOKEN:
            return True
        q = parse_qs(urlsplit(self.path).query)
        tok = (q.get("token") or [""])[0] or self.headers.get("X-Access-Token", "")
        return hmac.compare_digest(tok, ACCESS_TOKEN)

    def _require_token(self) -> bool:
        if self._token_ok():
            return True
        self._error(401, "需要访问口令：请在地址后面加上 ?token=你的口令")
        return False

    def _require_write(self) -> bool:
        """写课表数据。

        设了口令：口令就是凭证，从云端推数据也能通过；
        没设口令：退回「只允许本机」，手机端只能读。
        """
        if ACCESS_TOKEN:
            return True
        return self._require_local()

    def log_message(self, fmt, *args):  # 安静一点
        if debug_enabled():
            sys.stderr.write("  %s - %s\n" % (self.address_string(), fmt % args))

    def handle(self):
        # 浏览器关页面、curl 提前断开都会触发 ConnectionReset，不必打印整段堆栈
        try:
            super().handle()
        except (ConnectionResetError, ConnectionAbortedError, BrokenPipeError):
            pass

    # -- 路由 -------------------------------------------------------------
    def do_GET(self):
        path = urlsplit(self.path).path
        try:
            if path.startswith("/api/"):
                if not self._require_token():
                    return
                return self._api_get(path)
            return self._serve_static(path)
        except Exception:
            traceback.print_exc()
            self._error(500, "服务器内部错误")

    def do_HEAD(self):
        return self.do_GET()

    def do_POST(self):
        path = urlsplit(self.path).path
        try:
            if path.startswith("/api/") and not self._require_token():
                return

            if NO_IMPORT and path.startswith("/api/zf/"):
                return self._error(
                    403,
                    "这是免登录部署：云端不接收教务系统账号密码。"
                    "请在你自己电脑上导入，再用 push_data.py 推上来。",
                )

            if PUBLIC and path in ("/api/settings", "/api/timetable"):
                return self._error(
                    403,
                    "公开模式：服务器不保存任何数据，课表存在你自己的浏览器里。",
                )

            if path == "/api/settings":
                if not self._require_write():
                    return
                data = self._body_json()
                cur = load_settings()
                for k in SETTINGS_DEFAULT:
                    if k in data:
                        cur[k] = data[k]
                _write_json(SETTINGS_FILE, cur)
                return self._json(200, {"ok": True, "settings": cur})

            if path == "/api/timetable":
                if not self._require_write():
                    return
                data = self._body_json()
                payload = {
                    "courses": data.get("courses") or [],
                    "term": data.get("term") or "",
                    "xnm": data.get("xnm") or "",
                    "xqm": data.get("xqm") or "",
                }
                _write_json(TIMETABLE_FILE, payload)
                return self._json(200, {"ok": True, "count": len(payload["courses"])})

            if path == "/api/zf/login":
                if not self._require_local():
                    return
                return self._zf_login()

            if path == "/api/zf/timetable":
                if not self._require_local():
                    return
                return self._zf_timetable()

            if path == "/api/zf/captcha":
                if not self._require_local():
                    return
                return self._zf_captcha()

            if path == "/api/ocr":
                return self._ocr()

            self._error(404, "接口不存在")
        except Exception:
            traceback.print_exc()
            self._error(500, "服务器内部错误")

    def _ocr(self):
        """接收一张课表截图（PNG/JPEG 原始字节），用系统 OCR 还原课程。

        为什么放在服务端而不是 App 里：
          · 手机端要 OCR 得塞进 25MB 的识别模型
          · 服务端用 Windows 自带中文 OCR，零依赖，而且改算法不用重发版
        """
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            length = 0
        if length <= 0:
            return self._error(400, "没有收到图片")
        if length > 12 * 1024 * 1024:
            return self._error(413, "图片太大（上限 12MB）")

        data = self.rfile.read(length)
        if len(data) < 1024:
            return self._error(400, "图片内容为空")

        fd, tmp_path = tempfile.mkstemp(suffix=".png")
        try:
            with os.fdopen(fd, "wb") as fh:
                fh.write(data)
            if os.environ.get("OCR_DEBUG"):
                with open(os.path.join(HERE, "ocr_debug.png"), "wb") as fh:
                    fh.write(data)
                print("[ocr] 收到 %d 字节" % len(data), flush=True)
            result = ocr_screenshot(tmp_path)
        finally:
            try:
                os.unlink(tmp_path)
            except OSError:
                pass

        return self._json(200, result)

    def _api_get(self, path: str):
        if path == "/api/health":
            return self._json(200, {"ok": True, "local": self._is_local(),
                                    "your_ip": self._client_ip(),
                                    "rate_wait": self._rate_blocked_seconds()})
        if path == "/api/mode":
            return self._json(200, {"ok": True,
                                    "mode": "public" if PUBLIC else "personal"})
        if path == "/api/settings":
            if PUBLIC:
                # 公开模式不返回任何服务端设置，避免泄露
                return self._json(200, {"ok": True, "settings": dict(SETTINGS_DEFAULT)})
            return self._json(200, {"ok": True, "settings": load_settings()})
        if path == "/api/timetable":
            if PUBLIC:
                return self._json(200, {"ok": True, "data": None})
            return self._json(200, {"ok": True, "data": _read_json(TIMETABLE_FILE, None)})
        self._error(404, "接口不存在")

    def _client_ip(self) -> str:
        """真实访客 IP。

        走 frp 隧道时，服务端看到的对端永远是 127.0.0.1（隧道客户端在本机），
        如果直接拿它做限流，所有同学会共用一个配额。所以优先读转发头。
        """
        for header in ("X-Forwarded-For", "X-Real-IP", "CF-Connecting-IP",
                       "X-Forwarded", "X-Client-IP"):
            value = self.headers.get(header)
            if value:
                return value.split(",")[0].strip()
        return (self.client_address[0] or "").split("%")[0]

    def _rate_fails(self) -> tuple[str, list[float]]:
        ip = self._client_ip()
        now = time.time()
        fails = [t for t in _import_fails.get(ip, []) if now - t < _IMPORT_WINDOW]
        _import_fails[ip] = fails
        return ip, fails

    def _rate_blocked_seconds(self) -> int:
        """还要等多少秒才能再试；0 表示可以继续。"""
        _ip, fails = self._rate_fails()
        if len(fails) >= _IMPORT_FAIL_LIMIT:
            return max(1, int(_IMPORT_WINDOW - (time.time() - fails[0])))
        return 0

    def _rate_record_fail(self) -> None:
        ip, fails = self._rate_fails()
        fails.append(time.time())
        _import_fails[ip] = fails

    def _rate_clear(self) -> None:
        ip, _fails = self._rate_fails()
        _import_fails.pop(ip, None)

    # -- 教务系统 ---------------------------------------------------------
    def _zf_login(self):
        data = self._body_json()
        sid = (data.get("sid") or "").strip()
        captcha = (data.get("captcha") or "").strip()

        if sid:
            entry = _sessions.get(sid)
            if not entry:
                return self._error(400, "会话已过期，请重新填写账号密码")
            session: zf.ZfSession = entry["session"]
            username = entry["username"]
            password = entry["password"]
        else:
            base_url = (data.get("baseUrl") or "").strip()
            username = (data.get("username") or "").strip()
            password = data.get("password") or ""
            if not username or not password:
                return self._error(400, "请填写学号和密码")
            if PUBLIC:
                wait = self._rate_blocked_seconds()
                if wait:
                    mins = max(1, (wait + 59) // 60)
                    return self._error(
                        429,
                        f"密码连续错误太多次，请约 {mins} 分钟后再试"
                        "（成功导入不计入次数）",
                    )
            try:
                base, ctx = zf.parse_base(base_url)
            except zf.ZfError as exc:
                return self._error(400, exc.message)

            session = zf.ZfSession(base, ctx)
            try:
                session.open_login_page()
            except zf.ZfError as exc:
                return self._error(502, exc.message, diag=_safe(exc.diag))

            sid = uuid.uuid4().hex
            _purge_sessions()
            _sessions[sid] = {"session": session, "username": username,
                              "password": password, "created": time.time()}

        if getattr(session, "need_captcha", False) and not captcha:
            try:
                img, mime = session.fetch_captcha()
                b64 = zf.base64.b64encode(img).decode("ascii")
                return self._json(200, {"ok": True, "status": "need_captcha",
                                        "sid": sid,
                                        "captcha": f"data:{mime};base64,{b64}"})
            except zf.ZfError:
                # 取不到验证码图片就继续尝试直接登录，失败了再如实报错
                pass

        try:
            session.login(username, password, captcha)
        except zf.ZfError as exc:
            if exc.diag.get("need_captcha") or "验证码" in exc.message:
                try:
                    img, mime = session.fetch_captcha()
                    b64 = zf.base64.b64encode(img).decode("ascii")
                    return self._json(200, {
                        "ok": True, "status": "need_captcha", "sid": sid,
                        "error": exc.message,
                        "captcha": f"data:{mime};base64,{b64}",
                    })
                except zf.ZfError:
                    pass
            if PUBLIC:
                self._rate_record_fail()
            return self._error(401, exc.message, diag=_safe(exc.diag))

        # 登录成功，把账号记到设置里（密码不落盘）
        if PUBLIC:
            self._rate_clear()
        settings = load_settings()
        settings["baseUrl"] = session.base + session.ctx
        settings["username"] = username
        _write_json(SETTINGS_FILE, settings)

        return self._json(200, {"ok": True, "status": "ok", "sid": sid,
                                "username": username})

    def _zf_timetable(self):
        data = self._body_json()
        sid = (data.get("sid") or "").strip()
        entry = _sessions.get(sid)
        if not entry:
            return self._error(400, "会话已过期，请重新登录")

        session: zf.ZfSession = entry["session"]
        if not session.logged_in:
            return self._error(400, "尚未登录成功，请重新导入")

        xnm = str(data.get("xnm") or "").strip()
        xqm = str(data.get("xqm") or "3").strip()
        if not xnm:
            return self._error(400, "请选择学年")

        try:
            result = session.full_import_from_logged_in(xnm, xqm) \
                if hasattr(session, "full_import_from_logged_in") \
                else _fetch_after_login(session, xnm, xqm)
        except zf.ZfError as exc:
            return self._error(502, exc.message, diag=_safe(exc.diag))

        courses = result["courses"]
        if not courses:
            return self._error(404, "没有抓到课程，可能是该学期还没排课，或学期选择不对")

        payload = {"courses": courses, "term": result.get("term", ""),
                   "xnm": xnm, "xqm": xqm}

        # 公开模式：绝不落盘，数据直接回给浏览器，由浏览器自己保存
        if not PUBLIC:
            _write_json(TIMETABLE_FILE, payload)
            settings = load_settings()
            settings["xnm"] = xnm
            settings["xqm"] = xqm
            _write_json(SETTINGS_FILE, settings)

        return self._json(200, {"ok": True, "count": len(courses),
                                "term": result.get("term", ""),
                                "courses": courses})

    def _zf_captcha(self):
        data = self._body_json()
        entry = _sessions.get((data.get("sid") or "").strip())
        if not entry:
            return self._error(400, "会话已过期")
        try:
            img, mime = entry["session"].fetch_captcha()
        except zf.ZfError as exc:
            return self._error(502, exc.message)
        b64 = zf.base64.b64encode(img).decode("ascii")
        return self._json(200, {"ok": True, "captcha": f"data:{mime};base64,{b64}"})

    # -- 静态文件 ---------------------------------------------------------
    def _serve_static(self, path: str):
        if path in ("/", ""):
            path = "/index.html"
        rel = unquote(path).lstrip("/")
        full = os.path.normpath(os.path.join(WEB_DIR, rel))
        if not full.startswith(os.path.normpath(WEB_DIR)):
            return self._error(403, "非法路径")
        if os.path.isdir(full):
            full = os.path.join(full, "index.html")
        if not os.path.isfile(full):
            # 前端用 history 路由时回退到 index.html
            if "." not in os.path.basename(path):
                full = os.path.join(WEB_DIR, "index.html")
            else:
                return self._error(404, "文件不存在")

        ctype, _ = mimetypes.guess_type(full)
        if full.endswith(".webmanifest"):
            ctype = "application/manifest+json"
        if full.endswith(".js"):
            ctype = "text/javascript; charset=utf-8"
        if full.endswith(".css"):
            ctype = "text/css; charset=utf-8"
        if full.endswith(".html"):
            ctype = "text/html; charset=utf-8"
        ctype = ctype or "application/octet-stream"
        if ctype.startswith("text/") and "charset" not in ctype:
            ctype += "; charset=utf-8"

        with open(full, "rb") as f:
            body = f.read()
        extra = {"Service-Worker-Allowed": "/"} if full.endswith("sw.js") else {}
        self._send(200, body, ctype, extra)


def _fetch_after_login(session: zf.ZfSession, xnm: str, xqm: str) -> dict:
    raw = session.fetch_timetable(xnm, xqm)
    return {"courses": zf.normalize_courses(raw),
            "term": zf.term_label(xnm, xqm)}


def _safe(obj):
    try:
        json.dumps(obj)
        return obj
    except TypeError:
        return {k: str(v) for k, v in obj.items()}


def debug_enabled() -> bool:
    return os.environ.get("DEBUG", "") not in ("", "0")


def lan_ip() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


def main() -> None:
    os.makedirs(DATA_DIR, exist_ok=True)
    if not os.path.isdir(WEB_DIR):
        print("找不到 web 目录，请确认文件完整", file=sys.stderr)
        sys.exit(1)

    server = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    server.daemon_threads = True

    ip = lan_ip()
    print()
    print("  ╔══════════════════════════════════════════════╗")
    print("  ║            课程表服务已启动                  ║")
    print("  ╚══════════════════════════════════════════════╝")
    print()
    print(f"  电脑（可导入课表） : http://127.0.0.1:{PORT}")
    print(f"  手机（只能看课表） : http://{ip}:{PORT}")
    print()
    if PUBLIC:
        print("  模式：公开多用户（服务器不保存任何数据）")
        print("  · 密码只在内存里用一次，抓完课表立刻丢弃，不落盘")
        print("  · 每个访客的课表存在他自己的浏览器里，彼此看不到")
        print(f"  · 限流：同一 IP 每 {_IMPORT_WINDOW // 60} 分钟最多 {_IMPORT_FAIL_LIMIT} 次"
              f"「密码错误」（成功导入不计入）")
        print()
    if ACCESS_TOKEN:
        print("  已开启访问口令模式：地址后面要加 ?token=你的口令")
        print(f"  例：http://{ip}:{PORT}/?token=你的口令")
    else:
        print("  只在本机 / 同一 WiFi 内可用。")
        print("  想在外面用？见 README 的「不在同一网络怎么办」。")
    print()
    print("  按 Ctrl+C 停止。")
    print()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n  已停止。")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
