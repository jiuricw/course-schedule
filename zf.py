# -*- coding: utf-8 -*-
"""正方教务系统（jwglxt）客户端 —— 纯标准库实现，零第三方依赖。

登录流程（正方 jwglxt 经典版）::

    1. GET  {ctx}/xtgl/login_slogin.html      -> 拿 csrftoken + 会话 Cookie
    2. GET  {ctx}/xtgl/login_getPublicKey.html -> 拿 modulus / exponent (base64)
    3. 用 RSA(PKCS#1 v1.5) 加密密码，再 base64
    4. POST {ctx}/xtgl/login_slogin.html      -> 带 csrftoken / yhm / mm / yzm
    5. POST {ctx}/kbcx/xskbcx_cxXsgrkb.html   -> 返回 kbList JSON

说明：教务系统证书经常过期或自签名，这里先尝试正常校验，
失败一次后自动降级为不校验证书（仅本机到校内服务器，可接受）。
"""

from __future__ import annotations

import base64
import http.cookiejar
import json
import random
import re
import ssl
import urllib.error
import urllib.parse
import urllib.request

UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)

# 正方学期代码：3 = 第一学期（秋），12 = 第二学期（春），16 = 第三学期（夏）
XQM_FALLBACK = {"3": ["3", "1"], "12": ["12", "2"], "16": ["16", "3"]}

XQM_NAME = {
    "3": "第一学期（秋）", "1": "第一学期（秋）",
    "12": "第二学期（春）", "2": "第二学期（春）",
    "16": "第三学期（夏）",
}


def term_label(xnm: str, xqm: str) -> str:
    """拼一个可读的学期标签。

    注意：正方返回的 ``xqjmcMap`` 是「星期几」的映射（1->星期一），
    不是学期名，不能用它来显示学期。
    """
    name = XQM_NAME.get(str(xqm), "")
    if xnm:
        try:
            y = int(str(xnm))
            return f"{y}-{y + 1} 学年 {name}".strip()
        except (TypeError, ValueError):
            pass
    return name


class ZfError(Exception):
    """业务错误，message 会直接显示给用户。"""

    def __init__(self, message: str, **diag):
        super().__init__(message)
        self.message = message
        self.diag = diag


# --------------------------------------------------------------------------
# URL 处理
# --------------------------------------------------------------------------
def parse_base(user_input: str):
    """把用户随手粘贴的地址规整成 (base, ctx)。

    接受 ``jwgl.xxx.edu.cn``、``https://jwgl.xxx.edu.cn/jwglxt/xtgl/login_slogin.html``
    等各种写法，返回 ``('https://jwgl.xxx.edu.cn', '/jwglxt')``。
    """
    s = (user_input or "").strip()
    if not s:
        raise ZfError("请先填写教务系统地址")
    if not re.match(r"^https?://", s, re.I):
        s = "https://" + s

    p = urllib.parse.urlsplit(s)
    if not p.netloc:
        raise ZfError("教务系统地址格式不正确，例如 https://jwgl.xxx.edu.cn")

    # 域名只允许字母数字和 . - : [ ]，把带空格之类的输入挡在这里
    if not re.fullmatch(r"[A-Za-z0-9._\-:\[\]]+", p.netloc):
        raise ZfError(f"教务系统地址里的域名不合法：{p.netloc!r}")

    base = f"{p.scheme}://{p.netloc}"
    path = p.path or ""

    # 从路径里识别上下文（大多数学校是 /jwglxt）
    m = re.search(r"(/jwglxt)", path, re.I)
    if m:
        ctx = m.group(1)
    elif path and path not in ("/", ""):
        # 例如 /jwglxt/xxx 之外的部署，取第一段作为上下文
        first = "/" + path.strip("/").split("/")[0]
        ctx = first if first.lower() not in ("/xtgl", "/kbcx") else "/jwglxt"
    else:
        ctx = "/jwglxt"
    return base, ctx


# --------------------------------------------------------------------------
# RSA（PKCS#1 v1.5）加密 —— 标准库里没有，手写 pow 即可
# --------------------------------------------------------------------------
def _int_from_b64(text: str) -> int:
    """正方返回的 modulus/exponent 是 base64 的大端字节；个别版本返回十六进制。"""
    raw = base64.b64decode(text + "=" * (-len(text) % 4))
    try:
        txt = raw.decode("ascii")
        if txt and re.fullmatch(r"[0-9a-fA-F]+", txt):
            return int(txt, 16)
    except (UnicodeDecodeError, ValueError):
        pass
    return int.from_bytes(raw, "big")


def rsa_encrypt(plain: str, modulus_b64: str, exponent_b64: str) -> str:
    n = _int_from_b64(modulus_b64)
    e = _int_from_b64(exponent_b64)
    msg = plain.encode("utf-8")

    k = (n.bit_length() + 7) // 8          # 模长（字节）
    ps_len = k - len(msg) - 3
    if ps_len < 8:
        raise ZfError("密码过长，无法加密")

    # PKCS#1 v1.5: 0x00 || 0x02 || 非零随机填充 || 0x00 || 消息
    ps = bytes(random.randint(1, 255) for _ in range(ps_len))
    em = b"\x00\x02" + ps + b"\x00" + msg

    c = pow(int.from_bytes(em, "big"), e, n)
    return base64.b64encode(c.to_bytes(k, "big")).decode("ascii")


# --------------------------------------------------------------------------
# 会话
# --------------------------------------------------------------------------
class ZfSession:
    def __init__(self, base: str, ctx: str):
        self.base = base
        self.ctx = ctx
        self.jar = http.cookiejar.CookieJar()
        self._verified_opener = self._make_opener(verify=True)
        self._plain_opener = self._make_opener(verify=False)
        self.opener = self._verified_opener
        self.logged_in = False
        self.username = ""

    def _make_opener(self, verify: bool):
        ctx = ssl.create_default_context() if verify else ssl._create_unverified_context()
        op = urllib.request.build_opener(
            urllib.request.HTTPCookieProcessor(self.jar),
            urllib.request.HTTPSHandler(context=ctx),
        )
        op.addheaders = [
            ("User-Agent", UA),
            ("Accept", "*/*"),
            ("Accept-Language", "zh-CN,zh;q=0.9"),
        ]
        return op

    # -- 原始请求 ---------------------------------------------------------
    def _request(self, method: str, url: str, data: bytes | None = None,
                 extra_headers: dict | None = None, timeout: int = 25) -> bytes:
        req = urllib.request.Request(url, data=data, method=method)
        for k, v in (extra_headers or {}).items():
            req.add_header(k, v)

        for attempt in (0, 1):
            try:
                with self.opener.open(req, timeout=timeout) as resp:
                    return resp.read()
            except ssl.SSLError:
                if attempt == 0:
                    # 证书有问题：降级成不校验，用同一个 cookie jar 重试
                    self.opener = self._plain_opener
                    continue
                raise ZfError("与教务系统建立安全连接失败，请确认地址是否正确")
            except urllib.error.HTTPError as exc:
                body = b""
                try:
                    body = exc.read()
                except Exception:
                    pass
                raise ZfError(f"教务系统返回 HTTP {exc.code}", url=url,
                              body=body[:500].decode("utf-8", "replace"))
            except urllib.error.URLError as exc:
                raise ZfError(
                    f"连不上教务系统（{exc.reason}）。请检查地址、是否需要连校园网或 VPN。",
                    url=url,
                )
            except TimeoutError:
                raise ZfError("连接教务系统超时，可能需要在校园网 / VPN 环境下访问", url=url)
            except Exception as exc:  # InvalidURL 之类，兜底成可读提示
                raise ZfError(
                    f"请求教务系统失败（{type(exc).__name__}: {exc}）。"
                    "请检查地址是否完整、是否需要连校园网。",
                    url=url,
                )
        raise ZfError("请求教务系统失败")

    def _get(self, url: str, **kw) -> bytes:
        return self._request("GET", url, **kw)

    def _post(self, url: str, form: dict, **kw) -> bytes:
        body = urllib.parse.urlencode(form).encode("utf-8")
        return self._request(
            "POST", url, data=body,
            extra_headers={"Content-Type": "application/x-www-form-urlencoded"},
            **kw,
        )

    def url(self, path: str) -> str:
        return f"{self.base}{self.ctx}{path}"

    # -- 登录 -------------------------------------------------------------
    def open_login_page(self) -> str:
        """打开登录页，返回 HTML（同时建立会话、拿到 csrftoken）。内部保存 csrftoken。"""
        html = self._get(self.url("/xtgl/login_slogin.html")).decode("utf-8", "replace")
        self.csrftoken = extract_csrftoken(html)
        # 只认真正的验证码控件，避免把页面里出现的“验证码”字样当成需要验证码
        self.need_captcha = bool(
            re.search(r"kaptcha|kaptchaImage|name=[\"']yzm[\"']|id=[\"']yzm[\"']",
                      html, re.I)
        )
        self.login_html_len = len(html)
        return html

    def fetch_captcha(self) -> tuple[bytes, str]:
        """取验证码图片，返回 (bytes, mime)。"""
        for path in ("/kaptcha", "/xtgl/kaptcha"):
            try:
                raw = self._get(self.url(path))
                if raw[:2] in (b"\xff\xd8",) or raw[:4] == b"\x89PNG":
                    mime = "image/jpeg" if raw[:2] == b"\xff\xd8" else "image/png"
                    return raw, mime
            except ZfError:
                continue
        raise ZfError("教务系统要求验证码，但验证码图片获取失败")

    def login(self, username: str, password: str, captcha: str = "") -> None:
        # 公钥（拿不到就退化为明文密码，部分老版本支持）
        encrypted = password
        try:
            pub_raw = self._get(self.url("/xtgl/login_getPublicKey.html"))
            pub = json.loads(pub_raw.decode("utf-8"))
            encrypted = rsa_encrypt(password, pub["modulus"], pub["exponent"])
        except (ZfError, json.JSONDecodeError, KeyError):
            encrypted = password

        form = {
            "csrftoken": getattr(self, "csrftoken", ""),
            "yhm": username,
            "mm": encrypted,
            "language": "zh_CN",
        }
        if captcha:
            form["yzm"] = captcha

        html = self._post(self.url("/xtgl/login_slogin.html"), form).decode(
            "utf-8", "replace"
        )

        err = extract_login_error(html)
        if err:
            raise ZfError(err, need_captcha=bool(re.search(r"验证码", err)))

        if not self.is_authenticated():
            raise ZfError(
                "登录未成功：教务系统没有返回有效会话，可能是密码错误，"
                "或你学校改用了新的统一身份认证登录。"
            )

        self.logged_in = True
        self.username = username

    def is_authenticated(self) -> bool:
        """访问一个必须登录才能看的页面，判断会话是否有效。"""
        try:
            html = self._get(self.url("/xtgl/index_initMenu.html")).decode(
                "utf-8", "replace"
            )
        except ZfError:
            return False
        # 未登录时通常会被重定向回 login_slogin.html
        return bool(html) and "login_slogin" not in html

    # -- 课表 -------------------------------------------------------------
    def fetch_timetable(self, xnm: str, xqm: str) -> dict:
        """抓课表原始 JSON。xnm=学年(如 2025)，xqm=学期(3/12/16)。"""
        candidates = XQM_FALLBACK.get(str(xqm), [str(xqm)])
        last = {}
        for code in candidates:
            data = self._post(
                self.url("/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151&layout=default"),
                {"xnm": str(xnm), "xqm": code, "kzlx": "ck"},
            )
            text = data.decode("utf-8", "replace").strip()
            if not text.startswith("{"):
                # 返回了 HTML，说明会话失效
                raise ZfError(
                    "抓取课表失败：教务系统返回的是网页而不是数据，"
                    "通常是登录会话已失效或该学期没有课表。"
                )
            try:
                payload = json.loads(text)
            except json.JSONDecodeError:
                raise ZfError("课表数据解析失败，可能教务系统版本不同")
            last = payload
            if payload.get("kbList"):
                return payload
        return last

    def full_import(self, username: str, password: str, xnm: str, xqm: str,
                    captcha: str = "") -> dict:
        self.open_login_page()
        if self.need_captcha and not captcha:
            raise ZfError("需要验证码", need_captcha=True)
        self.login(username, password, captcha)
        raw = self.fetch_timetable(xnm, xqm)
        courses = normalize_courses(raw)
        return {"courses": courses, "raw_count": len(raw.get("kbList") or []),
                "term": term_label(xnm, xqm)}


# --------------------------------------------------------------------------
# 解析
# --------------------------------------------------------------------------
def extract_csrftoken(html: str) -> str:
    """登录页里 csrftoken 通常长这样：
    <input type="hidden" name="csrftoken" id="csrftoken" value="xxxx"/>
    """
    for pat in (
        r'<input[^>]*\bid="csrftoken"[^>]*>',
        r'<input[^>]*\bname="csrftoken"[^>]*>',
        r'<input[^>]*csrftoken[^>]*>',
    ):
        for tag in re.findall(pat, html, re.I):
            m = re.search(r'value="([^"]*)"', tag)
            if m:
                return m.group(1)
    m = re.search(r'csrftoken["\']?\s*[:=]\s*["\']([\w\-]+)["\']', html)
    return m.group(1) if m else ""


def extract_login_error(html: str) -> str:
    """从登录响应里抠出错提示，抠不到就返回空串。"""
    for pat in (
        r'<div[^>]*id="tips"[^>]*>(.*?)</div>',
        r'<div[^>]*class="[^"]*tips[^"]*"[^>]*>(.*?)</div>',
        r'<span[^>]*id="tips"[^>]*>(.*?)</span>',
    ):
        m = re.search(pat, html, re.I | re.S)
        if m:
            txt = re.sub(r"<[^>]+>", "", m.group(1))
            txt = re.sub(r"\s+", " ", txt).strip()
            if txt:
                return txt
    for kw in ("用户名或密码错误", "密码错误", "用户不存在", "验证码错误",
               "验证码不正确", "账号不存在", "密码不正确"):
        if kw in html:
            return kw
    return ""


def parse_weeks(zcd: str) -> list[int]:
    """解析周次，例如 '1-16周'、'1-8周,10-16周'、'2-16周(双)'。"""
    if not zcd:
        return []
    s = zcd.replace("周", "").replace("第", "")

    parity = None
    m = re.search(r"[（(]\s*(单|双)\s*[)）]", s)
    if m:
        parity = "odd" if m.group(1) == "单" else "even"
    s = re.sub(r"[（(][^)）]*[)）]", "", s)

    weeks: set[int] = set()
    for part in re.split(r"[,，、]", s):
        part = part.strip()
        if not part:
            continue
        rng = re.match(r"^(\d+)\s*-\s*(\d+)$", part)
        if rng:
            a, b = int(rng.group(1)), int(rng.group(2))
            if a <= b and b - a < 60:
                weeks.update(range(a, b + 1))
        elif part.isdigit():
            weeks.add(int(part))

    if parity == "odd":
        weeks = {w for w in weeks if w % 2 == 1}
    elif parity == "even":
        weeks = {w for w in weeks if w % 2 == 0}
    return sorted(w for w in weeks if 1 <= w <= 60)


def parse_periods(jcs: str) -> tuple[int, int]:
    """解析节次，例如 '1-2' -> (1, 2)；'3' -> (3, 3)。"""
    if not jcs:
        return (0, 0)
    m = re.match(r"\s*(\d+)\s*(?:-\s*(\d+))?", str(jcs))
    if not m:
        return (0, 0)
    start = int(m.group(1))
    end = int(m.group(2)) if m.group(2) else start
    return (start, max(start, end))


def _clean(text) -> str:
    if text is None:
        return ""
    s = str(text)
    s = re.sub(r"<br\s*/?>", " ", s, flags=re.I)
    s = re.sub(r"<[^>]+>", "", s)
    return re.sub(r"\s+", " ", s).strip()


def normalize_courses(raw: dict) -> list[dict]:
    """把正方的 kbList 整理成前端好用的结构，并按内容去重。"""
    out: list[dict] = []
    seen: set[tuple] = set()

    for item in raw.get("kbList") or []:
        name = _clean(item.get("kcmc"))
        if not name:
            continue

        try:
            weekday = int(item.get("xqj") or 0)
        except (TypeError, ValueError):
            weekday = 0
        start, end = parse_periods(item.get("jcs"))
        weeks = parse_weeks(_clean(item.get("zcd")))

        if not (1 <= weekday <= 7) or start < 1:
            continue

        course = {
            "name": name,
            "teacher": _clean(item.get("xm")),
            "location": _clean(item.get("cdmc")),
            "campus": _clean(item.get("xqmc")),
            "weekday": weekday,
            "start": start,
            "end": end,
            "weeks": weeks,
        }

        key = (course["name"], course["teacher"], course["location"],
               course["weekday"], course["start"], course["end"],
               tuple(course["weeks"]))
        if key in seen:
            continue
        seen.add(key)
        out.append(course)

    out.sort(key=lambda c: (c["weekday"], c["start"], c["name"]))
    return out
