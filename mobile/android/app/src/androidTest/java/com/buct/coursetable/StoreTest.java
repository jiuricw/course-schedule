package com.buct.coursetable;

import android.content.Context;
import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class StoreTest {
    @Test public void isolatedTermsRollbackAndReopen() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String file = "fixture-only.db";
        context.deleteDatabase(file);
        ScheduleDb db = Room.databaseBuilder(context, ScheduleDb.class, file).build();
        try {
            ScheduleDb.Store dao = db.store();
            ScheduleDb.Term t = dao.current();
            assertEquals(0, dao.count(t.id));
            Course c = new Course();
            c.name = "模拟课"; c.start = 2; c.end = 4; c.weekday = 3; c.weeks = "1,3,11";
            assertEquals(1, dao.apply(t.id, Arrays.asList(c,c), "模拟", false));
            assertEquals(0, dao.apply(t.id, Collections.singletonList(c), "模拟", false));
            assertEquals(0, dao.courses(t.id, 2, 0).size());
            assertEquals(0, dao.courses(t.id, 3, 2).size());
            assertEquals(1, dao.courses(t.id, 3, 3).size());
            Course bad = new Course();
            assertThrows(IllegalArgumentException.class, () -> dao.apply(t.id, Arrays.asList(c,bad), "模拟", true));
            assertThrows(IllegalArgumentException.class, () -> dao.apply(t.id, Collections.emptyList(), "模拟", true));
            assertEquals(1, dao.count(t.id));
            assertEquals(2, dao.history(t.id).size());
            ScheduleDb.Term other = new ScheduleDb.Term();
            other.name = "第二学期";
            dao.activate(other);
            assertEquals(0, dao.count(other.id));
            assertEquals(1, dao.count(t.id));
            dao.activate(t);
            db.close();
            db = Room.databaseBuilder(context, ScheduleDb.class, file).build();
            assertEquals("模拟课", db.store().courses(db.store().current().id, 11, 0).get(0).name);
        } finally { db.close(); context.deleteDatabase(file); }
    }
}
