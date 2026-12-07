# -*- coding: utf-8 -*-
"""服务健康自检：本机 + 公网 + OCR 全链路。"""
import json
import ssl
import time
import urllib.error
import urllib.request

BASE = "http://127.0.0.1:8765"
PUBLIC = "https://frp-bar.com:10922"


def call(url, data=None, ctype=None, timeout=30):
    req = urllib.request.Request(url, data=data)
    if ctype:
        req.add_header("Content-Type", ctype)
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    try:
        with urllib.request.urlopen(req, timeout=timeout, context=ctx) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()
    except Exception as e:  # noqa: BLE001
        return -1, str(e).encode()


def main():
    with open("tunnel_token.txt", encoding="utf-8") as f:
        tok = f.read().strip()

    ok = True

    print("=== 本机 %s ===" % BASE)
    code, body = call(BASE + "/api/health?token=" + tok)
    print("  health   -> %s %s" % (code, body.decode("utf-8")[:90]))
    ok &= code == 200

    code, body = call(BASE + "/api/mode?token=" + tok)
    print("  mode     -> %s %s" % (code, body.decode("utf-8")[:60]))
    ok &= code == 200

    code, body = call(BASE + "/?token=" + tok)
    print("  首页      -> %s %d bytes" % (code, len(body)))
    ok &= code == 200

    with open("mobile/ocr_lab/shot.png", "rb") as f:
        png = f.read()
    t0 = time.time()
    code, body = call(BASE + "/api/ocr?token=" + tok, data=png, ctype="image/png", timeout=120)
    res = json.loads(body)
    n = len(res.get("courses") or [])
    print("  OCR       -> %s %.1fs ok=%s 课程数=%s" % (code, time.time() - t0, res.get("ok"), n))
    ok &= code == 200 and bool(res.get("ok"))

    print()
    print("=== 公网 %s ===" % PUBLIC)
    code, body = call(PUBLIC + "/?token=" + tok)
    print("  首页      -> %s %d bytes" % (code, len(body)))
    ok &= code == 200

    code, body = call(PUBLIC + "/api/mode?token=" + tok)
    print("  api       -> %s %s" % (code, body.decode("utf-8")[:60]))
    ok &= code == 200

    print()
    print("结论:", "全部正常" if ok else "有异常")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
