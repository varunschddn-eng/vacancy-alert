package com.veer.vacancyalert;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

final class Notifier {
    static final String CH_NEW = "new_posts";
    static final String CH_REMIND = "reminders";

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CH_NEW, "New vacancies", NotificationManager.IMPORTANCE_DEFAULT));
        nm.createNotificationChannel(new NotificationChannel(
                CH_REMIND, "Last-date reminders", NotificationManager.IMPORTANCE_HIGH));
    }

    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            return c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void show(Context c, int id, String channel, String title, String text) {
        channels(c);
        if (!allowed(c)) return;
        Notification n = new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp(c))
                .setAutoCancel(true)
                .build();
        c.getSystemService(NotificationManager.class).notify(id, n);
    }

    static String tag(Post p) {
        return p.contractual() ? "🟠 Contractual" : "🟢 Permanent";
    }

    static void newPosts(Context c, List<Post> fresh) {
        if (fresh.size() <= 3) {
            for (Post p : fresh) {
                show(c, p.id.hashCode(), CH_NEW, "New post · " + tag(p) + " · " + p.source, p.title);
            }
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < fresh.size() && i < 6; i++) {
                Post p = fresh.get(i);
                sb.append("• ").append(p.source).append(": ").append(p.title).append('\n');
            }
            if (fresh.size() > 6) sb.append("…and ").append(fresh.size() - 6).append(" more");
            show(c, 1001, CH_NEW, fresh.size() + " new English posts", sb.toString().trim());
        }
    }

    /** Reminds about saved posts 7, 3 and 1 day(s) before the last date. */
    static void reminders(Context c, List<Post> posts, Store st) {
        Set<String> saved = st.set("saved");
        Set<String> sent = st.set("sent");
        LocalDate today = LocalDate.now();
        boolean changed = false;
        for (Post p : posts) {
            if (!saved.contains(p.id)) continue;
            String d = st.effectiveDate(p);
            if (d == null) continue;
            LocalDate last;
            try {
                last = LocalDate.parse(d);
            } catch (Exception e) {
                continue;
            }
            long left = ChronoUnit.DAYS.between(today, last);
            if (left < 0 || left > 7) continue;
            int step = left <= 1 ? 1 : (left <= 3 ? 3 : 7);
            String key = p.id + ":" + d + ":" + step;
            if (sent.contains(key)) continue;
            String when = left == 0 ? "today" : (left == 1 ? "tomorrow" : "in " + left + " days");
            show(c, (p.id + step).hashCode(), CH_REMIND,
                    "Last date " + when + " · " + p.source, p.title);
            sent.add(key);
            changed = true;
        }
        if (changed) st.putSet("sent", sent);
    }
}
