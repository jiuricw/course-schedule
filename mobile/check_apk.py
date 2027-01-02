"""Check the actual APK, exercise its bundled parser in Edge, and reject legacy assets."""
import argparse
from pathlib import Path
import json
import tempfile
from zipfile import ZipFile

import test_extract as fixtures

MOBILE = Path(__file__).resolve().parent
APP = MOBILE / "android/app"
DEFAULT_APK = APP / "build/outputs/apk/debug/app-debug.apk"


def check(path):
    with ZipFile(path) as apk:
        names = apk.namelist()
        assert "assets/dump_page.js" not in names
        assert not any(x.endswith((".properties.local", ".jks", ".sqlite3", ".keystore")) for x in names)
        assert "assets/example.json" in names
        sample = json.loads(apk.read("assets/example.json"))
        assert len(sample["courses"]) == 3
        code = apk.read("assets/extract.js")
        assert code == (APP / "src/main/assets/extract.js").read_bytes()
        region = apk.read("assets/region.js")
        assert region == (APP / "src/main/assets/region.js").read_bytes()
        for network_api in (b"fetch(", b"XMLHttpRequest", b"sendBeacon", b"WebSocket"):
            assert network_api not in region
        for name in names:
            if name.endswith((".dex", ".arsc", ".js", ".xml")):
                data = apk.read(name)
                for pattern in ("frp-bar.com", "coursetable.token", "/api/ocr", "CourseTableNative", "__CTResult"):
                    assert pattern.encode() not in data and pattern.encode("utf-16-le") not in data, (name,pattern)
        assert any(name.startswith("assets/mlkit-google-ocr-models/") and "chinese" in name.lower()
                   for name in names), "Missing Chinese OCR resources"
    java = "\n".join(p.read_text(encoding="utf-8") for p in (APP / "src/main/java").rglob("*.java"))
    for pattern in ("addJavascriptInterface(", "@JavascriptInterface", ".proceed(", "X509TrustManager",
                    "getCookie(", "HostnameVerifier", "HttpURLConnection", "Log.d(", "Log.i("):
        assert pattern not in java, pattern
    assert "handler::cancel" in java
    with tempfile.TemporaryDirectory(prefix="ct-apk-") as directory:
        for label, body, mock, source, count in [
            ("grid",fixtures.A,None,"dom_grid",6),
            ("list",fixtures.N,None,"dom_list",9),
            ("portal",fixtures.FRAME,None,"dom_grid",6),
            ("nested",fixtures.embedded(fixtures.ROWS),None,"dom_list",1),
            ("cards",fixtures.CARDS,None,"dom_cards",1),
            ("selected",fixtures.J_SELECTS + fixtures.E,"strict_terms","zhengfang_api",1),
            ("phone",fixtures.PHONE_WRAP,"empty","dom_grid",2),
            ("compat","<script>Array.from=undefined;</script>" + fixtures.PHONE_GRID,None,"dom_grid",2),
            ("week_nodes",fixtures.WEEK_GRIDS["BT_separate_nodes"],None,"dom_grid",2),
            ("week_folded",fixtures.WEEK_GRIDS["BY_folded"],None,"dom_grid",2),
            ("week_partial",fixtures.week_grid(fixtures.MONDAY_TEXT,"待定"),"partial_weeks","zhengfang_api",2),
            ("week_plain",fixtures.WEEK_GRIDS["CQ_plain_detail"],None,"dom_grid",2),
            ("week_filter",fixtures.NUMBER_FILTER + fixtures.PHONE_GRID,None,"dom_grid",2),
            ("week_index",fixtures.NUMBER_INDEX + fixtures.PHONE_GRID,None,"dom_grid",2),
            ("week_wait",fixtures.delayed_week_grid(),"partial_weeks","zhengfang_api",2),
            ("week_calendar",fixtures.WEEK_GRIDS["DP_calendar"],None,"dom_grid",2),
            ("week_clock",fixtures.WEEK_GRIDS["DC_trailing_clock"],None,"dom_grid",2),
            ("week_tooltip",fixtures.WEEK_GRIDS["DM_slot_tooltip"],None,"dom_grid",2),
            ("week_format",fixtures.week_grid("待定","待定"),"formatted","zhengfang_api",2),
            ("week_ranges",fixtures.week_grid("待定","待定"),"segments","zhengfang_api",2),
        ]:
            page = Path(directory) / (label + ".html")
            page.write_text(fixtures.build_page(body, code.decode(), mock),encoding="utf-8")
            result = fixtures.extract_result(fixtures.run_edge(str(page), directory))
            assert result and result.get("ok") and result["source"] == source, label
            assert len(result["courses"]) == count and result["courses"][0]["weeks"], label
            if label in ("phone", "compat") or label.startswith("week_"):
                assert result["term"] == fixtures.SECOND_TERM, label
                monday, thursday = result["courses"]
                assert not monday["review"] and not thursday["review"], label
                assert monday["weekText"] and thursday["weekText"], label
                if label in ("phone", "week_filter", "week_index", "week_wait"):
                    assert monday["weekText"] == fixtures.MONDAY_TEXT, label
                    assert thursday["weekText"] == fixtures.THURSDAY_TEXT, label
                assert (monday["name"], monday["weekday"], monday["start"], monday["end"],
                        monday["weeks"], monday["teacher"], monday["location"]) == (
                        "示例英语4", 1, 1, 2, fixtures.PHONE_WEEKS, "林老师", "二教C-405"), label
                assert (thursday["name"], thursday["weekday"], thursday["start"], thursday["end"],
                        thursday["weeks"], thursday["teacher"], thursday["location"]) == (
                        "示例系统原理", 4, 1, 3, fixtures.THURSDAY_WEEKS, "陈老师", "实验楼B-201"), label
            print(label, source, count, "OK")
    print(path.name, "OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("apk",type=Path,nargs="?",default=DEFAULT_APK)
    check(parser.parse_args().apk)
