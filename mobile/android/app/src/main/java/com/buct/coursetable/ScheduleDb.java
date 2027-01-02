package com.buct.coursetable;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Database;
import androidx.room.Entity;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.PrimaryKey;
import androidx.room.Query;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.Transaction;
import androidx.room.Update;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Database(entities = {ScheduleDb.Term.class, Course.class, ScheduleDb.ImportRecord.class}, version = 1)
public abstract class ScheduleDb extends RoomDatabase {
    private static volatile ScheduleDb instance;
    static final ExecutorService IO = Executors.newSingleThreadExecutor();

    static synchronized Store open(Context context) {
        if (instance == null) {
            instance = Room.databaseBuilder(context.getApplicationContext(), ScheduleDb.class,
                    "course-local.db").build();
        }
        return instance.store();
    }

    abstract Store store();

    @Entity(tableName = "terms")
    public static class Term {
        @PrimaryKey(autoGenerate = true) public long id;
        @NonNull public String name = "我的学期", times = Rules.defaultTimes();
        public long monday = LocalDate.now().with(java.time.DayOfWeek.MONDAY).toEpochDay();
        public boolean active = true, reminders;

        int currentWeek() { return Rules.week(LocalDate.ofEpochDay(monday), LocalDate.now()); }
    }

    @Entity(tableName = "imports")
    public static class ImportRecord {
        @PrimaryKey(autoGenerate = true) public long id;
        public long termId, created;
        @NonNull public String source = "";
        public int total, added;
        public boolean replaced;
    }

    @Dao
    public static abstract class Store {
        @Query("SELECT * FROM terms WHERE active=1 LIMIT 1") abstract Term selected();
        @Query("SELECT * FROM terms ORDER BY monday DESC, id DESC") abstract List<Term> terms();
        @Query("UPDATE terms SET active=0") abstract void unselect();
        @Update abstract int update(Term t);
        @Insert abstract long add(Term t);
        @Query("SELECT * FROM courses WHERE termId=:term AND (:week=0 OR instr(','||weeks||',', ','||:week||',')>0) "
                + "AND (:day=0 OR weekday=:day) ORDER BY weekday, start, id")
        abstract List<Course> courses(long term, int week, int day);
        @Query("SELECT count(*) FROM courses WHERE termId=:term") abstract int count(long term);
        @Query("SELECT name FROM courses WHERE termId=:term ORDER BY id") abstract List<String> courseNames(long term);
        @Query("DELETE FROM courses WHERE termId=:term") abstract void clearTerm(long term);
        @Query("DELETE FROM courses WHERE termId=:term AND id=:id") abstract void delete(long term, long id);
        @Insert(onConflict = OnConflictStrategy.IGNORE) abstract long insert(Course c);
        @Update abstract int update(Course c);
        @Insert abstract void record(ImportRecord record);
        @Query("SELECT * FROM imports WHERE termId=:term ORDER BY id DESC LIMIT 20")
        abstract List<ImportRecord> history(long term);

        @Transaction
        Term current() {
            Term t = selected();
            if (t == null) {
                t = new Term();
                t.id = add(t);
            }
            return t;
        }

        @Transaction
        void activate(Term t) {
            if (t.name.trim().isEmpty() || LocalDate.ofEpochDay(t.monday).getDayOfWeek().getValue() != 1
                    || !Rules.validTimes(t.times)) throw new IllegalArgumentException();
            unselect();
            t.active = true;
            if (t.id == 0) t.id = add(t);
            else if (update(t) != 1) throw new IllegalArgumentException();
        }

        @Transaction
        void save(Course c) {
            if (c.problem() != null) throw new IllegalArgumentException();
            if (c.id == 0 ? insert(c) == -1 : update(c) != 1) throw new IllegalArgumentException();
        }

        /** Validate before any deletion. UNIQUE also protects notes during repeated merge imports. */
        @Transaction
        int apply(long term, List<Course> list, String source, boolean replace) {
            if (list.isEmpty() || list.size() > 300 || current().id != term) throw new IllegalArgumentException();
            for (Course c : list) {
                if (c.problem() != null || c.review || c.id != 0) throw new IllegalArgumentException();
            }
            if (replace) clearTerm(term);
            ImportRecord log = new ImportRecord();
            log.termId = term;
            log.source = source;
            log.replaced = replace;
            log.created = System.currentTimeMillis();
            log.total = list.size();
            for (Course c : list) {
                c.termId = term;
                c.source = source;
                if (insert(c) != -1) log.added++;
            }
            record(log);
            return log.added;
        }
    }
}
