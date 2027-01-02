package com.buct.coursetable;

import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

public class RulesTest {
    @Test public void canonicalWeekRanges() {
        assertEquals("1,2,4,5,7,8,11,13,14,16,17", Rules.weeks("1-2周,4-5周,7-8周,11-13周(单),14-16周(双),17周"));
        assertEquals("1,3,5,7,19", Rules.weeks("１－７周（单），第19周，1\u200b周"));
        assertEquals("2,4,6", Rules.weeks("2-7双周"));
        assertEquals("1-3,7-9", Rules.summary("1,2,3,7,8,9"));
        for (String s : new String[]{"", "单", "1-40", "30-1", "第0周", "1,错误", "2(单)"})
            assertEquals("", Rules.weeks(s));
    }
    @Test public void previewPreservesGapsInWeekRanges() {
        Course c = new Course();
        c.weeks = Rules.weeks("1-2周,4-5周,7-8周,11-12周,14-15周,17周");
        assertEquals("周次 1-2、4-5、7-8、11-12、14-15、17",c.weekLabel());
        c.weeks = Rules.weeks("1-8周,10-17周");
        assertEquals("周次 1-8、10-17",c.weekLabel());
        c.weeks = "";
        assertEquals("周次待确认",c.weekLabel());
    }
    @Test public void nativeWeekReaderCoversSplitRangesWithoutAcceptingPartialFields() {
        String expected = "1,2,4,5,7,8,11,12,14,15,17";
        assertEquals(expected,Rules.weeks("1-2周4-5周7-8周11-1\n2周14-15周17周"));
        assertEquals(expected,Rules.weeks("第１週至第２週、4~5、7至8、11-12、14-15、17周"));
        assertEquals("1,3,5,7,10,12,14,16",Rules.weeks("第1-8周（单周），10-17周（双）"));
        assertEquals("2,4,6,8,11,13,15",Rules.weeks("2-8双周、11-15（单）周"));
        assertEquals("1,2,4,5,10",Rules.weeks("1-2周/4‐5周|10周"));
        for (String bad : new String[]{"第2周,待定","2026","1-8周,38周","1-2节","1-2周,9-8","9:30","2(单)","1-6周(双)(单)"})
            assertEquals(bad,"",Rules.weeks(bad));
    }
    @Test public void dates() {
        LocalDate first = LocalDate.of(2026, 2, 23);
        assertEquals(0, Rules.week(first, first.minusDays(1)));
        assertEquals(1, Rules.week(first, first.plusDays(6)));
        assertEquals(2, Rules.week(first, first.plusDays(7)));
        assertTrue(Rules.validTimes(Rules.defaultTimes()));
        assertFalse(Rules.validTimes(Rules.defaultTimes().replace("08:50", "08:40")));
    }
    @Test public void noImplicitWeekly() {
        Course c = new Course();
        c.name = "模拟课"; c.weekday = 1; c.start = 1; c.end = 3;
        assertNotNull(c.problem());
        c.weeks = "1,3,5";
        assertNull(c.problem());
        c.end = 17;
        assertNotNull(c.problem());
    }
}
