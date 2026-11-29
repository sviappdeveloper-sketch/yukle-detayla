package com.mobihome.yukledetayla;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * Çalışma planı hatırlatıcıları.
 * Web tarafı ayarları JSON olarak verir: {"on":true,"title":"...","items":[{"h":20,"m":0,"days":[1,2,3,4,5]}],"msgs":["..."]}
 * (days: 0 = Pazar … 6 = Cumartesi). Her seferinde yalnızca en yakın hatırlatma kurulur; çalınca bildirim
 * gösterilir ve sıradaki kurulur. Telefon yeniden başlayınca BootReceiver hatırlatmaları yeniden kurar.
 */
final class Reminders {
    static final String CHANNEL = "ders_hatirlatma";
    static final String ACTION = "com.mobihome.yukledetayla.REMINDER";
    private static final String PREF = "yd_reminders";
    private static final int NOTIF_ID = 7301;

    private Reminders() {}

    static void createChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Ders hatırlatıcıları", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Çalışma planındaki gün ve saatlerde ders çalışma hatırlatması");
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {}
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static void save(Context c, String json) {
        prefs(c).edit().putString("cfg", json == null ? "" : json).apply();
        scheduleNext(c);
    }

    private static JSONObject load(Context c) {
        try {
            String s = prefs(c).getString("cfg", "");
            return s == null || s.isEmpty() ? null : new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static PendingIntent alarmIntent(Context c) {
        Intent i = new Intent(c, ReminderReceiver.class).setAction(ACTION);
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void scheduleNext(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = alarmIntent(c);
        am.cancel(pi);
        JSONObject cfg = load(c);
        if (cfg == null || !cfg.optBoolean("on", false)) return;
        long next = nextTime(cfg, System.currentTimeMillis());
        if (next <= 0) return;
        try {
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
            }
        } catch (Throwable t) {
            try { am.set(AlarmManager.RTC_WAKEUP, next, pi); } catch (Throwable ignored) {}
        }
    }

    /** Ayarlardaki en yakın gelecek zaman (milisaniye), yoksa -1. */
    static long nextTime(JSONObject cfg, long now) {
        JSONArray items = cfg.optJSONArray("items");
        if (items == null) return -1;
        long best = -1;
        for (int d = 0; d <= 7; d++) {
            for (int k = 0; k < items.length(); k++) {
                JSONObject it = items.optJSONObject(k);
                if (it == null) continue;
                JSONArray days = it.optJSONArray("days");
                Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(now);
                cal.add(Calendar.DAY_OF_YEAR, d);
                int dow = cal.get(Calendar.DAY_OF_WEEK) - 1; // 0 = Pazar
                boolean ok = false;
                if (days != null) for (int j = 0; j < days.length(); j++) if (days.optInt(j, -1) == dow) ok = true;
                if (!ok) continue;
                cal.set(Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, it.optInt("h", 20))));
                cal.set(Calendar.MINUTE, Math.max(0, Math.min(59, it.optInt("m", 0))));
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                long t = cal.getTimeInMillis();
                if (t > now + 30_000 && (best < 0 || t < best)) best = t;
            }
            if (best > 0) return best;
        }
        return best;
    }

    static boolean canNotify(Context c) {
        if (Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        return NotificationManagerCompat.from(c).areNotificationsEnabled();
    }

    static void show(Context c) {
        JSONObject cfg = load(c);
        if (cfg == null || !cfg.optBoolean("on", false) || !canNotify(c)) return;
        createChannel(c);
        String title = cfg.optString("title", "Yükle Detayla");
        String body = "📚 Ders çalışma zamanı!";
        JSONArray msgs = cfg.optJSONArray("msgs");
        if (msgs != null && msgs.length() > 0) {
            SharedPreferences p = prefs(c);
            int n = p.getInt("msgIdx", 0);
            body = msgs.optString(n % msgs.length(), body);
            p.edit().putInt("msgIdx", n + 1).apply();
        }
        Intent open = new Intent(c, MainActivity.class)
                .putExtra("open", "study")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(0xFF2F5D50)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(content);
        try { NotificationManagerCompat.from(c).notify(NOTIF_ID, b.build()); } catch (SecurityException ignored) {}
    }
}
