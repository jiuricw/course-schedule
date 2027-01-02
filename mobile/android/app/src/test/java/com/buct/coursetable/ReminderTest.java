package com.buct.coursetable;

import java.time.*;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReminderTest {
    @Test public void skipOffWeeksAndExpiredAlerts() {
        ScheduleDb.Term t = new ScheduleDb.Term();
        t.monday = LocalDate.parse("2026-02-23").toEpochDay();
        Course c = new Course();
        c.start = 1; c.weekday = 1; c.weeks = "1,3";
        ZoneId z = ZoneId.of("Asia/Shanghai");
        long alert = LocalDateTime.of(2026,2,23,7,50).atZone(z).toInstant().toEpochMilli();
        assertNull(Reminders.next(t, Collections.singletonList(c),alert-1,z));
        t.reminders = true;
        assertEquals(alert,Reminders.next(t, Collections.singletonList(c),alert-1,z).alertAt);
        long week3 = alert + 14*86400000L;
        assertEquals(week3,Reminders.next(t, Collections.singletonList(c),alert,z).alertAt);
        assertNull(Reminders.next(t, Collections.singletonList(c),week3,z));
    }
}
