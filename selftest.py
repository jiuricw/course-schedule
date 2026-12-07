# -*- coding: utf-8 -*-
"""自测：不连教务系统，用构造数据验证解析与加密逻辑。

运行::

    python selftest.py
"""

import base64
import json
import random
import sys

import zf

FAILS = []


def check(name, got, want):
    ok = got == want
    print(f"  {'PASS' if ok else 'FAIL'}  {name}")
    if not ok:
        print(f"        期望: {want!r}")
        print(f"        实际: {got!r}")
        FAILS.append(name)


def check_true(name, cond, detail=""):
    print(f"  {'PASS' if cond else 'FAIL'}  {name}")
    if not cond:
        if detail:
            print(f"        {detail}")
        FAILS.append(name)


# --------------------------------------------------------------------------
print("\n[1] 地址规整 parse_base")
cases = [
    ("jwgl.example.edu.cn", ("https://jwgl.example.edu.cn", "/jwglxt")),
    ("https://jwgl.example.edu.cn/jwglxt", ("https://jwgl.example.edu.cn", "/jwglxt")),
    ("https://jwgl.example.edu.cn/jwglxt/xtgl/login_slogin.html",
     ("https://jwgl.example.edu.cn", "/jwglxt")),
    ("http://10.1.2.3/jwglxt/", ("http://10.1.2.3", "/jwglxt")),
    ("https://jw.example.edu.cn/", ("https://jw.example.edu.cn", "/jwglxt")),
]
for raw, want in cases:
    check(repr(raw), zf.parse_base(raw), want)

print("\n[2] csrftoken 提取")
html1 = '<input type="hidden" name="csrftoken" id="csrftoken" value="ABC123xyz"/>'
check("标准写法", zf.extract_csrftoken(html1), "ABC123xyz")
html2 = "<input value='Q9' name='csrftoken'>"
check("属性顺序颠倒", zf.extract_csrftoken(html2), "")
html3 = '<input id="csrftoken" value="zz-99" name="csrftoken">'
check("value 在中间", zf.extract_csrftoken(html3), "zz-99")
check("找不到时返回空串", zf.extract_csrftoken("<html></html>"), "")

print("\n[3] 登录错误提取")
check("tips 结构",
      zf.extract_login_error('<div id="tips">用户名或密码错误</div>'),
      "用户名或密码错误")
check("朴素关键词",
      zf.extract_login_error("<p>您输入的验证码错误</p>"),
      "验证码错误")
check("成功页面无错误",
      zf.extract_login_error('<div id="tips"> </div><script>location.href="index"</script>'),
      "")

print("\n[4] 周次解析 parse_weeks")
check("1-16周", zf.parse_weeks("1-16周"), list(range(1, 17)))
check("单周 1-15周(单)", zf.parse_weeks("1-15周(单)"), [1, 3, 5, 7, 9, 11, 13, 15])
check("双周 2-16周（双）", zf.parse_weeks("2-16周（双）"), [2, 4, 6, 8, 10, 12, 14, 16])
check("分段 1-8周,10-16周",
      zf.parse_weeks("1-8周,10-16周"),
      list(range(1, 9)) + list(range(10, 17)))
check("单点 5周", zf.parse_weeks("5周"), [5])
check("空值", zf.parse_weeks(""), [])

print("\n[5] 节次解析 parse_periods")
check("1-2", zf.parse_periods("1-2"), (1, 2))
check("3-4", zf.parse_periods("3-4"), (3, 4))
check("单节 5", zf.parse_periods("5"), (5, 5))
check("空值", zf.parse_periods(""), (0, 0))

print("\n[6] 课表整理 normalize_courses")
mock = {
    "kbList": [
        {"kcmc": "高等数学A", "xm": "张伟", "cdmc": "教1-101",
         "xqj": "1", "jcs": "1-2", "zcd": "1-16周", "xqmc": "主校区"},
        {"kcmc": "数据结构", "xm": "李娜", "cdmc": "实验楼302",
         "xqj": "2", "jcs": "3-4", "zcd": "1-8周,10-16周"},
        {"kcmc": "大学英语<br/>（视听说）", "xm": "王芳", "cdmc": "外语楼205",
         "xqj": "3", "jcs": "5-6", "zcd": "2-16周(双)"},
        # 完全重复的一条，应被去重
        {"kcmc": "高等数学A", "xm": "张伟", "cdmc": "教1-101",
         "xqj": "1", "jcs": "1-2", "zcd": "1-16周", "xqmc": "主校区"},
        # 无效数据，应被跳过
        {"kcmc": "", "xqj": "1", "jcs": "1-2", "zcd": "1周"},
        {"kcmc": "周次乱码的课", "xm": "X", "cdmc": "Y",
         "xqj": "8", "jcs": "1-2", "zcd": "1周"},
    ]
}
courses = zf.normalize_courses(mock)
check("去重后数量", len(courses), 3)
check("按(周几,节次)排序", [c["name"] for c in courses],
      ["高等数学A", "数据结构", "大学英语 （视听说）"])
check("教师字段", courses[0]["teacher"], "张伟")
check("地点字段", courses[1]["location"], "实验楼302")
check("分段周次", courses[1]["weeks"],
      list(range(1, 9)) + list(range(10, 17)))
check("单双周过滤", courses[2]["weeks"], [2, 4, 6, 8, 10, 12, 14, 16])
check("HTML 标签被清理", courses[2]["name"], "大学英语 （视听说）")
check("跨节次", (courses[1]["start"], courses[1]["end"]), (3, 4))

print("\n[7] RSA 加密（生成 1024 位密钥做往返验证）")


def is_probable_prime(n, rounds=24):
    if n < 2:
        return False
    for p in (2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37):
        if n % p == 0:
            return n == p
    d, r = n - 1, 0
    while d % 2 == 0:
        d //= 2
        r += 1
    for _ in range(rounds):
        a = random.randrange(2, n - 1)
        x = pow(a, d, n)
        if x in (1, n - 1):
            continue
        for _ in range(r - 1):
            x = x * x % n
            if x == n - 1:
                break
        else:
            return False
    return True


def gen_prime(bits):
    while True:
        p = random.getrandbits(bits) | (1 << (bits - 1)) | 1
        if is_probable_prime(p):
            return p


random.seed(20261201)
p, q = gen_prime(512), gen_prime(512)
n = p * q
e = 65537
d = pow(e, -1, (p - 1) * (q - 1))
k = (n.bit_length() + 7) // 8

mod_b64 = base64.b64encode(n.to_bytes(k, "big")).decode()
exp_b64 = base64.b64encode(e.to_bytes(3, "big")).decode()

password = "MyP@ssw0rd-测试"
cipher_b64 = zf.rsa_encrypt(password, mod_b64, exp_b64)

check("密文长度 = 模长", len(base64.b64decode(cipher_b64)), k)

c = int.from_bytes(base64.b64decode(cipher_b64), "big")
em = pow(c, d, n).to_bytes(k, "big")
check_true("PKCS#1 v1.5 头部正确", em[:2] == b"\x00\x02", em[:2])
sep = em.index(b"\x00", 2)
plain = em[sep + 1:]
check("解密后与原文一致", plain.decode("utf-8"), password)

# 十六进制形式的 modulus 也要能识别（RSA 有随机填充，不能比较密文，要比中间值）
mod_hex_b64 = base64.b64encode(format(n, "x").encode()).decode()
check("modulus 十六进制形式被正确识别", zf._int_from_b64(mod_hex_b64), n)
check("modulus 字节形式被正确识别", zf._int_from_b64(mod_b64), n)

print("\n" + "=" * 46)
if FAILS:
    print(f"  {len(FAILS)} 项失败：{FAILS}")
    sys.exit(1)
print("  全部通过 ✓")
