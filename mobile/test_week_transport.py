"""Check the week expression passed from the real web extractor to Android's Rules.java."""
from contextlib import contextmanager
from pathlib import Path
import json
import subprocess
import tempfile
import time

import test_extract as web

RULES = Path(__file__).resolve().parent / "android/app/src/main/java/com/buct/coursetable/Rules.java"

# Compile the production parser directly. A second implementation of the Java
# rules here would not detect a discrepancy with the code on the phone.
JAVA = r"""
package com.buct.coursetable;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
public class CheckWeeks {
    public static void main(String[] args) throws Exception {
        int n = 0;
        for (String line : Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8)) {
            String[] fields = line.split("\t",-1);
            String actual = Rules.weeks(fields[0]);
            if (!fields[1].equals(actual) ||
                    !actual.isEmpty() && !Rules.weeks(Rules.summary(actual)).equals(actual)) {
                throw new AssertionError("Week field " + fields[0] + " expected " + fields[1] + " got " + actual);
            }
            n++;
        }
        if (n != Integer.parseInt(args[1])) throw new AssertionError("Missing fields");
        System.out.println("Browser to Android: " + n + " week expressions OK");
    }
}
"""


def samples():
    for a in range(1, 31):
        for b in range(a, 31):
            for suffix, parity in [("", None), ("（单周）", 1), ("(双)", 0)]:
                expected = [w for w in range(a, b+1) if parity is None or w % 2 == parity]
                yield f"第{a}周至第{b}周{suffix}", expected
                yield f"{a}-{b}周{suffix}", expected
                yield f"第{a}~{b}{suffix}周", expected
    yield web.MONDAY_TEXT, web.PHONE_WEEKS
    yield web.THURSDAY_TEXT, web.THURSDAY_WEEKS
    yield "1-8周（单周），10-17周（双）", [1,3,5,7,10,12,14,16]
    yield "2-8双周、11-15（单）周", [2,4,6,8,11,13,15]
    yield "第１９周", [19]
    yield "1-7(单),10", [1,3,5,7,10]
    yield "第１週至第２週、4~5、7至8、11-12、14-15、17周", web.PHONE_WEEKS
    yield "1-8周10-17周", web.THURSDAY_WEEKS
    for invalid in ("1-2周,第31周", "1-6周,待定", "活动周", "(1-2节)"):
        yield invalid, []


@contextmanager
def browser_workspace():
    work = tempfile.TemporaryDirectory(prefix="ct-weeks-")
    try:
        yield work.name
    finally:
        # Edge's helper processes can retain their output handles on Windows
        # briefly after the main browser exits. Retry only a sharing violation.
        for attempt in range(21):
            try:
                work.cleanup()
                break
            except PermissionError as exc:
                if getattr(exc, "winerror", None) != 32 or attempt == 20:
                    raise
                time.sleep(0.5)


def main():
    cases = list(samples())
    code, marker, _ = Path(web.SRC).read_text(encoding="utf-8").partition("  (async function main()")
    assert marker, "Missing extractor entry point"
    expressions = json.dumps([value for value, _ in cases])
    page = ('<!doctype html><meta charset="utf-8"><pre id="res"></pre>'
            + web.NUMBER_INDEX + web.NUMBER_FILTER + "<script>"
            + "const parseField=" + code + "return weekField;})();"
            + "const values=" + expressions + ".map(v=>parseField(v));"
            + "document.getElementById('res').textContent=JSON.stringify(values);</script>")
    with browser_workspace() as work:
        root = Path(work)
        (root / "cases.html").write_text(page, encoding="utf-8")
        values = web.extract_result(web.run_edge(str(root / "cases.html"), work))
        assert isinstance(values, list) and len(values) == len(cases)
        with (root / "weeks.tsv").open("w", encoding="utf-8") as file:
            for (expression, expected), record in zip(cases, values):
                assert record["weeks"] == expected, (expression, record)
                file.write(record["weekText"] + "\t" + ",".join(map(str, expected)) + "\n")
        (root / "CheckWeeks.java").write_text(JAVA, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", work, str(RULES), "CheckWeeks.java"],
                       cwd=work, check=True, timeout=60)
        subprocess.run(["java", "-cp", work, "com.buct.coursetable.CheckWeeks", "weeks.tsv", str(len(cases))],
                       cwd=work, check=True, timeout=60)


if __name__ == "__main__":
    main()
