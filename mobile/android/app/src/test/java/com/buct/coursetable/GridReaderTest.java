package com.buct.coursetable;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
import static com.buct.coursetable.GridReader.*;

public class GridReaderTest {
    @Test public void coordinatesAndUncertainty() {
        List<Box> boxes = Arrays.asList(new Box("星期二", 380, 30, 18), new Box("周一", 160, 31, 20),
                new Box("1-2节", 40, 150, 22), new Box("3-5", 40, 360, 22),
                new Box("数据结构", 144, 92, 21), new Box("张老师", 145, 123, 18),
                new Box("A201", 151, 154, 20), new Box("１－７周（单）", 155, 197, 16),
                new Box("网络实验", 362, 346, 18));
        List<Course> courses = parse(boxes);
        assertEquals(2, courses.size());
        Course c = courses.get(0);
        assertEquals("数据结构", c.name);
        assertEquals("张老师", c.teacher);
        assertEquals("A201", c.location);
        assertEquals("1,3,5,7", c.weeks);
        assertTrue(c.review);
        Course other = courses.get(1);
        assertEquals(2, other.weekday);
        assertEquals(5, other.end);
        assertEquals("", other.weeks);
        assertNotNull(other.problem());
        assertTrue(parse(boxes.subList(1, boxes.size())).isEmpty());
        assertTrue(parse(boxes.subList(4, boxes.size())).isEmpty());
    }
}
