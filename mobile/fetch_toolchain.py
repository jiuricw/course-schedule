# -*- coding: utf-8 -*-
"""下载 Android 构建工具链（后台跑，供打包 APK 用）。"""
import os
import sys
import time
import urllib.request

BASE = os.path.dirname(os.path.abspath(__file__))
DL = os.path.join(BASE, "_dl")
os.makedirs(DL, exist_ok=True)

ITEMS = [
    ("cmdline-tools.zip",
     "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip"),
    ("gradle.zip",
     "https://mirrors.cloud.tencent.com/gradle/gradle-8.7-bin.zip"),
]


def fetch(name, url):
    dst = os.path.join(DL, name)
    if os.path.exists(dst) and os.path.getsize(dst) > 1024 * 1024:
        print(f"[skip] {name} 已存在 {os.path.getsize(dst)/1024/1024:.1f} MB", flush=True)
        return True
    tmp = dst + ".part"
    t0 = time.time()
    last = 0
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
        with urllib.request.urlopen(req, timeout=60) as r, open(tmp, "wb") as f:
            total = int(r.headers.get("Content-Length") or 0)
            got = 0
            while True:
                chunk = r.read(256 * 1024)
                if not chunk:
                    break
                f.write(chunk)
                got += len(chunk)
                if got - last > 20 * 1024 * 1024:
                    last = got
                    pct = f"{got*100/total:.0f}%" if total else "?"
                    print(f"  {name}: {got/1024/1024:.0f} MB / {total/1024/1024:.0f} MB ({pct})", flush=True)
        os.replace(tmp, dst)
        print(f"[ok] {name} {os.path.getsize(dst)/1024/1024:.1f} MB in {time.time()-t0:.1f}s", flush=True)
        return True
    except Exception as exc:
        print(f"[fail] {name}: {type(exc).__name__}: {exc}", flush=True)
        if os.path.exists(tmp):
            os.remove(tmp)
        return False


def main():
    ok = True
    for name, url in ITEMS:
        if not fetch(name, url):
            ok = False
    print("ALL_DONE" if ok else "SOME_FAILED", flush=True)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
