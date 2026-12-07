import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 独立验证 Java 侧的周次解析规则（与 LoginActivity.parseWeeksFromText 同一套正则）。
 * 用 JDK 单文件运行： java WeekTest.java
 */
public class WeekTest {

    static final Pattern RANGE = Pattern.compile("(\\d{1,2})\\s*[-~－至]\\s*(\\d{1,2})\\s*周");
    static final Pattern SINGLE = Pattern.compile("(\\d{1,2})(?!\\d)\\s*周");

    static TreeSet<Integer> parse(String raw) {
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\u200b' || ch == '\u2060' || ch == '\ufeff' || ch == '\u00ad') {
                continue;
            }
            if (ch >= '\uff10' && ch <= '\uff19') {
                clean.append((char) (ch - 0xfee0));
            } else if (ch == '\uff0d') {
                clean.append('-');
            } else {
                clean.append(ch);
            }
        }
        String text = clean.toString();
        TreeSet<Integer> set = new TreeSet<>();
        for (String seg : text.split("[,，;；、]")) {
            boolean odd = seg.contains("(单)") || seg.contains("（单）") || seg.contains("单周");
            boolean even = seg.contains("(双)") || seg.contains("（双）") || seg.contains("双周");
            Matcher m = RANGE.matcher(seg);
            while (m.find()) {
                add(set, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), odd, even);
            }
            Matcher s = SINGLE.matcher(seg);
            while (s.find()) {
                if (s.end() < seg.length() && seg.charAt(s.end()) == '数') {
                    continue;
                }
                int v = Integer.parseInt(s.group(1));
                add(set, v, v, odd, even);
            }
        }
        return set;
    }

    static void add(TreeSet<Integer> set, int a, int b, boolean odd, boolean even) {
        if (a < 1 || b < a || b > 30) {
            return;
        }
        for (int w = a; w <= b; w++) {
            if (odd && w % 2 == 0) {
                continue;
            }
            if (even && w % 2 == 1) {
                continue;
            }
            set.add(w);
        }
    }

    public static void main(String[] args) {
        String[][] cases = {
                {"1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周",
                 "[1, 2, 4, 5, 7, 8, 11, 13, 14, 16, 17]"},
                {"3周,6周,9周,12周,15周", "[3, 6, 9, 12, 15]"},
                {"第19周", "[19]"},
                {"1-7周,9-11周(单),12-17周",
                 "[1, 2, 3, 4, 5, 6, 7, 9, 11, 12, 13, 14, 15, 16, 17]"},
                {"1-2周,5-9周,11-17周",
                 "[1, 2, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 16, 17]"},
                // 带零宽字符
                {"1\u200b-2周,4\u200b-5周", "[1, 2, 4, 5]"},
                // 全角数字
                {"\uff11-\uff17周", "[1, 2, 3, 4, 5, 6, 7]"},
        };

        int bad = 0;
        for (String[] c : cases) {
            String got = parse(c[0]).toString();
            boolean ok = got.equals(c[1]);
            if (!ok) {
                bad++;
            }
            System.out.printf("%s  %-42s -> %s%s%n",
                    ok ? "OK  " : "FAIL", c[0], got, ok ? "" : "   期望 " + c[1]);
        }
        System.out.println();
        System.out.println(bad == 0 ? "全部通过" : ("失败 " + bad + " 项"));
        if (bad > 0) {
            System.exit(1);
        }
    }
}
