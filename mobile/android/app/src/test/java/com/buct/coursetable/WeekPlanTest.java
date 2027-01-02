package com.buct.coursetable;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class WeekPlanTest {
    private static Course lesson(int day, int start, int end) {
        Course c = new Course();
        c.weekday = day;
        c.start = start;
        c.end = end;
        return c;
    }

    @Test public void nestedAndChainedOverlapsAreAllReachable() {
        Course a = lesson(1,1,4), b = lesson(1,2,2), c = lesson(1,4,6);
        Course d = lesson(1,7,8), e = lesson(2,1,2);
        List<WeekPlan.Block> blocks = WeekPlan.column(Arrays.asList(a,b,c,d,e),1);
        assertEquals(2,blocks.size());
        assertEquals(Arrays.asList(a,b,c), blocks.get(0).courses);
        assertEquals(1,blocks.get(0).start);
        assertEquals(6,blocks.get(0).end);
        assertEquals(Arrays.asList(d),blocks.get(1).courses);
        assertTrue(WeekPlan.column(Arrays.asList(a,e),7).isEmpty());
    }

    @Test public void firstLastAndCustomTimesUseTheTermClock() {
        String[] times = Rules.defaultTimes().split("\n");
        assertEquals("08:00–08:45",WeekPlan.time(times,1,1));
        times[1] = "08:51-09:32";
        assertEquals("08:51–23:25",WeekPlan.time(times,2,16));
    }
}
