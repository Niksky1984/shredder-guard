package com.wordshredder.guard;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Which app is in front (to catch taps on paused apps) and how long he used each app (for Mom and Dad). Needs "Usage access". */
final class Usage {
    private Usage() {}

    static final int RESUMED = 1;   // UsageEvents.Event.ACTIVITY_RESUMED (= MOVE_TO_FOREGROUND)
    static final int PAUSED = 2;    // UsageEvents.Event.ACTIVITY_PAUSED (= MOVE_TO_BACKGROUND)

    static boolean hasAccess(Context c) {
        try {
            AppOpsManager ao = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = Build.VERSION.SDK_INT >= 29
                ? ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName())
                : ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    /** The newest app that came to the front in the last ms milliseconds: {package, activity class, time}. null = none. */
    static Object[] lastResumed(Context c, long ms) {
        try {
            UsageStatsManager um = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            UsageEvents ev = um.queryEvents(now - ms, now);
            UsageEvents.Event e = new UsageEvents.Event();
            Object[] last = null;
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == RESUMED) last = new Object[]{e.getPackageName(), String.valueOf(e.getClassName()), e.getTimeStamp()};
            }
            return last;
        } catch (Exception e) {
            return null;
        }
    }

    /** Minutes today in these apps. */
    static int minutesToday(Context c, java.util.Set<String> pkgs) {
        long ms = 0;
        for (Map.Entry<String, Long> x : day(c, midnight(0), System.currentTimeMillis()).entrySet()) if (pkgs.contains(x.getKey())) ms += x.getValue();
        return (int) (ms / 60000);
    }

    private static long midnight(int daysAgo) {
        Calendar k = Calendar.getInstance();
        k.set(Calendar.HOUR_OF_DAY, 0);
        k.set(Calendar.MINUTE, 0);
        k.set(Calendar.SECOND, 0);
        k.set(Calendar.MILLISECOND, 0);
        k.add(Calendar.DAY_OF_YEAR, -daysAgo);
        return k.getTimeInMillis();
    }

    /** Milliseconds in front per app between start and end. */
    static Map<String, Long> day(Context c, long start, long end) {
        Map<String, Long> fg = new HashMap<>();
        try {
            UsageStatsManager um = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            UsageEvents ev = um.queryEvents(start, end);
            UsageEvents.Event e = new UsageEvents.Event();
            Map<String, Long> open = new HashMap<>();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                String key = e.getPackageName() + "/" + e.getClassName();
                if (e.getEventType() == RESUMED) open.put(key, e.getTimeStamp());
                else if (e.getEventType() == PAUSED) {
                    Long s = open.remove(key);
                    if (s != null) add(fg, e.getPackageName(), e.getTimeStamp() - s);
                }
            }
            long stop = Math.min(end, System.currentTimeMillis());
            for (Map.Entry<String, Long> o : open.entrySet()) add(fg, o.getKey().split("/")[0], stop - o.getValue());
        } catch (Exception ignored) {
        }
        return fg;
    }

    private static void add(Map<String, Long> m, String p, long ms) {
        if (ms <= 0 || ms > 24 * 3600_000L) return;
        Long v = m.get(p);
        m.put(p, (v == null ? 0 : v) + ms);
    }

    private static String label(PackageManager pm, String p) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(p, 0);
            return String.valueOf(pm.getApplicationLabel(ai));
        } catch (Exception e) {
            return p;
        }
    }

    /** log/usage.json: minutes per app for today and the 6 days before. */
    static void report(Context c) {
        if (!hasAccess(c)) return;
        try {
            PackageManager pm = c.getPackageManager();
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            JSONObject days = new JSONObject(), labels = new JSONObject();
            String own = c.getPackageName();
            for (int d = 0; d < 7; d++) {
                long a = midnight(d), b = d == 0 ? System.currentTimeMillis() : midnight(d - 1);
                Map<String, Long> fg = day(c, a, b);
                JSONObject apps = new JSONObject();
                long total = 0;
                for (Map.Entry<String, Long> x : fg.entrySet()) {
                    String p = x.getKey();
                    if (p.equals(own) || p.equals("android") || p.contains("systemui") || p.contains("launcher") || p.contains("com.miui.home")) continue;
                    long min = Math.round(x.getValue() / 60000.0);
                    if (min < 1) continue;
                    apps.put(p, min);
                    total += min;
                    if (!labels.has(p)) labels.put(p, label(pm, p));
                }
                JSONObject day = new JSONObject();
                day.put("total", total);
                day.put("apps", apps);
                days.put(f.format(new Date(a)), day);
            }
            JSONObject body = new JSONObject();
            body.put("at", System.currentTimeMillis());
            body.put("days", days);
            body.put("labels", labels);
            String tok = Prefs.get(c, "token"), url = Checker.base(c) + "log/usage.json";
            String cur = Net.get(url, tok, "application/vnd.github+json");
            String sha = cur == null ? null : new JSONObject(cur).optString("sha", null);
            JSONObject req = new JSONObject();
            req.put("message", "usage");
            req.put("content", Base64.encodeToString(body.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            if (sha != null && !sha.isEmpty()) req.put("sha", sha);
            Net.put(url, tok, req.toString());
        } catch (Exception ignored) {
        }
    }

    static SharedPreferences p(Context c) {
        return Prefs.p(c);
    }
}
