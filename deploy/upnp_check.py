# -*- coding: utf-8 -*-
"""探测家用路由器是否支持 UPnP，以及它拿到的 WAN IP 是不是公网地址。

用法::

    python deploy/upnp_check.py

判断逻辑：
  * 如果 WAN IP 是公网地址 且 与"外面看到你的 IP"一致  → 可以做端口映射，直连
  * 如果是 100.64.x ~ 100.127.x                      → 运营商 CGNAT，做不了
  * 如果是 10.x / 172.16-31.x / 192.168.x             → 路由器后面还有一层 NAT

只读探测，不修改路由器任何配置。
"""

import re
import socket
import sys
import urllib.request
import xml.etree.ElementTree as ET

SSDP_ADDR = "239.255.255.250"
SSDP_PORT = 1900
NS = "{urn:schemas-upnp-org:device-1-0}"


def ssdp_discover(timeout=3.0):
    """向局域网广播 M-SEARCH，返回路由器描述文件的 URL 列表。"""
    searches = [
        "urn:schemas-upnp-org:device:InternetGatewayDevice:1",
        "urn:schemas-upnp-org:service:WANIPConnection:1",
        "upnp:rootdevice",
    ]
    found = []
    for st in searches:
        msg = "\r\n".join([
            "M-SEARCH * HTTP/1.1",
            f"HOST: {SSDP_ADDR}:{SSDP_PORT}",
            'MAN: "ssdp:discover"',
            "MX: 2",
            f"ST: {st}",
            "", "",
        ]).encode()
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.settimeout(timeout)
        try:
            sock.sendto(msg, (SSDP_ADDR, SSDP_PORT))
        except OSError as exc:
            print(f"  广播失败({st}): {exc}")
            sock.close()
            continue
        while True:
            try:
                data, _addr = sock.recvfrom(65507)
            except socket.timeout:
                break
            except OSError:
                break
            text = data.decode("utf-8", "replace")
            m = re.search(r"(?im)^LOCATION:\s*(\S+)", text)
            if m and m.group(1) not in found:
                found.append(m.group(1))
        sock.close()
    return found


def find_wan_service(desc_url):
    """从设备描述里找出 WANIPConnection / WANPPPConnection 的 controlURL。"""
    try:
        with urllib.request.urlopen(desc_url, timeout=6) as r:
            xml_text = r.read().decode("utf-8", "replace")
    except Exception as exc:
        return None, None, f"取描述失败: {exc}"

    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as exc:
        return None, None, f"XML 解析失败: {exc}"

    base = ""
    m = re.search(r"<URLBase>(.*?)</URLBase>", xml_text, re.S | re.I)
    if m:
        base = m.group(1).strip()

    for svc in root.iter(f"{NS}service"):
        stype = svc.findtext(f"{NS}serviceType", "") or ""
        if "WANIPConnection" in stype or "WANPPPConnection" in stype:
            ctl = svc.findtext(f"{NS}controlURL", "") or ""
            if not ctl:
                continue
            if ctl.startswith("http"):
                return stype, ctl, None
            # 相对路径：拼到描述文件所在目录
            if base:
                root_url = base
            else:
                m2 = re.match(r"(https?://[^/]+)", desc_url)
                root_url = m2.group(1) if m2 else desc_url
            if not ctl.startswith("/"):
                ctl = "/" + ctl
            return stype, root_url.rstrip("/") + ctl, None
    return None, None, "描述里没有 WANConnection 服务（可能路由器不支持 UPnP 端口映射）"


def soap_call(url, service_type, action, inner="", timeout=6):
    body = (
        '<?xml version="1.0"?>'
        '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
        's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
        f"<s:Body><u:{action} xmlns:u=\"{service_type}\">{inner}</u:{action}></s:Body>"
        "</s:Envelope>"
    )
    req = urllib.request.Request(
        url, data=body.encode("utf-8"), method="POST",
        headers={
            "Content-Type": 'text/xml; charset="utf-8"',
            "SOAPACTION": f'"{service_type}#{action}"',
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read().decode("utf-8", "replace")


def classify(ip):
    if not ip:
        return "未知"
    parts = ip.split(".")
    if len(parts) != 4:
        return "不是 IPv4"
    try:
        a, b = int(parts[0]), int(parts[1])
    except ValueError:
        return "格式异常"
    if a == 10:
        return "私有地址（路由器后面还有一层 NAT）"
    if a == 172 and 16 <= b <= 31:
        return "私有地址"
    if a == 192 and b == 168:
        return "私有地址"
    if a == 100 and 64 <= b <= 127:
        return "运营商 CGNAT（大内网，做不了端口映射）"
    if a == 127:
        return "回环地址"
    return "公网地址 ✅"


def main():
    print("=" * 56)
    print("  路由器 UPnP / 公网 IP 探测")
    print("=" * 56)

    print("\n[1] 搜索局域网内的 UPnP 网关（M-SEARCH）...")
    desc_urls = ssdp_discover()
    if not desc_urls:
        print("  没找到任何 UPnP 设备。")
        print("  可能原因：路由器关闭了 UPnP，或网络屏蔽了组播。")
        print("  → 到路由器后台（192.168.31.1）看看 UPnP 是否开启。")
        return 1
    for u in desc_urls:
        print(f"  {u}")

    print("\n[2] 查找 WAN 连接服务...")
    svc_type = ctl_url = None
    for u in desc_urls:
        stype, ctl, err = find_wan_service(u)
        if stype and ctl:
            svc_type, ctl_url = stype, ctl
            print(f"  服务类型 : {stype}")
            print(f"  控制地址 : {ctl}")
            break
        elif err:
            print(f"  {u} -> {err}")

    if not ctl_url:
        print("\n  没找到可用的 WANConnection 服务，无法读取 WAN IP。")
        return 1

    print("\n[3] 读取路由器 WAN IP...")
    try:
        resp = soap_call(ctl_url, svc_type, "GetExternalIPAddress")
    except Exception as exc:
        print(f"  调用失败: {exc}")
        return 1

    m = re.search(r"<NewExternalIPAddress>(.*?)</NewExternalIPAddress>", resp)
    wan_ip = m.group(1).strip() if m else ""
    print(f"  WAN IP    : {wan_ip or '(空)'}")
    print(f"  类型判定  : {classify(wan_ip)}")

    print("\n[4] 还要验证一件事：这个 IP 是不是外面真正看到的 IP")
    try:
        with urllib.request.urlopen("https://api.ipify.org", timeout=10) as r:
            public_ip = r.read().decode().strip()
        print(f"  外网看到的 IP : {public_ip}")
        if wan_ip and public_ip:
            if wan_ip == public_ip:
                print("  ✅ 完全一致 —— 你有真实公网 IP，可以做端口映射，不需要隧道！")
            else:
                print("  ❌ 不一致 —— 路由器 WAN IP 和外部看到的 IP 不同，")
                print("     说明上面还有运营商一层 NAT（CGNAT），端口映射无效。")
    except Exception as exc:
        print(f"  查询失败（不影响前面的结论）: {exc}")

    return 0


if __name__ == "__main__":
    sys.exit(main())
