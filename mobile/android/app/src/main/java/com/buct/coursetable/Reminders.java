package com.buct.coursetable;

import android.app.*;
import android.content.*;
import android.os.Build;
import java.time.*;
import java.util.List;

/** One inexact local alarm at a time. Re-read Room before showing a private notification. */
public final class Reminders extends BroadcastReceiver {
    static final String ACTION = "com.buct.coursetable.REMIND";
    private static final String CHANNEL = "upcoming";
    static final int REQUEST = 202;

    static final class Next {
        long alertAt, courseId;
        String title, location;
    }

    static Next next(ScheduleDb.Term term, List<Course> courses, long now, ZoneId zone) {
        Next best = null;
        if (!term.reminders) return null;
        String[] times = term.times.split("\n");
        for (Course c : courses) {
            LocalTime time = LocalTime.parse(times[c.start - 1].substring(0, 5));
            for (String week : c.weeks.split(",")) {
                LocalDate date = LocalDate.ofEpochDay(term.monday).plusWeeks(Integer.parseInt(week)-1)
                        .plusDays(c.weekday - 1);
                long at = date.atTime(time).atZone(zone).minusMinutes(10).toInstant().toEpochMilli();
                if (at <= now || (best != null && best.alertAt <= at)) continue;
                best = new Next();
                best.alertAt = at;
                best.courseId = c.id;
                best.title = c.name;
                best.location = time + "  " + c.location;
            }
        }
        return best;
    }

    static void refresh(Context context) {
        Context app = context.getApplicationContext();
        ScheduleDb.IO.execute(() -> schedule(app, null));
    }
    @Override public void onReceive(Context context, Intent event) {
        PendingResult result = goAsync();
        ScheduleDb.IO.execute(() -> {
            try { schedule(context, event); } finally { result.finish(); }
        });
    }
    private static void schedule(Context app, Intent event) {
        AlarmManager alarms = app.getSystemService(AlarmManager.class);
        NotificationManager notices = app.getSystemService(NotificationManager.class);
        Intent intent = new Intent(app,Reminders.class).setAction(ACTION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent existing = PendingIntent.getBroadcast(app,0,intent,PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (existing != null) alarms.cancel(existing);
        ScheduleDb.Store dao = ScheduleDb.open(app);
        ScheduleDb.Term t = dao.current();
        if (!t.reminders || !notices.areNotificationsEnabled()) return;
        long now = System.currentTimeMillis();
        List<Course> courses = dao.courses(t.id,0,0);
        ZoneId zone = ZoneId.systemDefault();
        if (event != null && ACTION.equals(event.getAction())) {
            long expected = event.getLongExtra("at", 0);
            Next due = next(t, courses, expected-1, zone);
            if (due != null && due.alertAt == expected && due.courseId == event.getLongExtra("id",-1)
                    && now >= expected && now < expected + 10 * 60000L) {
                notices.createNotificationChannel(new NotificationChannel(CHANNEL,"上课提醒",NotificationManager.IMPORTANCE_DEFAULT));
                PendingIntent open = PendingIntent.getActivity(app,0,new Intent(app,MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),flags);
                Notification notification = new Notification.Builder(app,CHANNEL)
                        .setSmallIcon(R.drawable.ic_reminder).setVisibility(Notification.VISIBILITY_PRIVATE)
                        .setContentTitle(due.title).setContentText(due.location).setContentIntent(open)
                        .setAutoCancel(true).build();
                if (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    notices.notify(1,notification);
                }
            }
        }
        Next upcoming = next(t,courses,now,zone);
        if (upcoming == null) return;
        intent.putExtra("at",upcoming.alertAt).putExtra("id",upcoming.courseId);
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,upcoming.alertAt,PendingIntent.getBroadcast(app,0,intent,flags));
    }
}
