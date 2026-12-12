package com.wordshredder.guard;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.util.Base64;

import org.json.JSONArray;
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

    private static boolean skip(String p, String own) {
        return p == null || p.equals(own) || p.equals("android") || p.contains("systemui") || p.contains("launcher") || p.contains("com.miui.home");
    }

    private static String cat(PackageManager pm, String p) {
        try {
            if (Build.VERSION.SDK_INT < 26) return "other";
            switch (pm.getApplicationInfo(p, 0).category) {
                case ApplicationInfo.CATEGORY_GAME: return "game";
                case ApplicationInfo.CATEGORY_VIDEO: return "video";
                case ApplicationInfo.CATEGORY_SOCIAL: return "social";
                case ApplicationInfo.CATEGORY_AUDIO: return "music";
                case ApplicationInfo.CATEGORY_IMAGE: return "photo";
                case ApplicationInfo.CATEGORY_NEWS: return "news";
                case ApplicationInfo.CATEGORY_MAPS: return "maps";
                case ApplicationInfo.CATEGORY_PRODUCTIVITY: return "tools";
                default: return "other";
            }
        } catch (Exception e) {
            return "other";
        }
    }

    /** 📊 One day in detail: minutes per app, opens per app, minutes per hour, screen unlocks, first / last use, minutes in sleep time. */
    static JSONObject dayDetail(Context c, long start, long end, int nightFrom, int nightTo, boolean nightOn, JSONObject labels, JSONObject cats, JSONObject[] nowOut) throws Exception {
        PackageManager pm = c.getPackageManager();
        String own = c.getPackageName();
        Map<String, Long> fg = new HashMap<>();
        Map<String, Integer> opens = new HashMap<>();
        boolean[] used = new boolean[1440];
        int pickups = 0;
        String prevPkg = "";
        UsageStatsManager um = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        UsageEvents ev = um.queryEvents(start, end);
        UsageEvents.Event e = new UsageEvents.Event();
        Map<String, Long> open = new HashMap<>();
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            int t = e.getEventType();
            if (t == 18) { pickups++; continue; }                       // KEYGUARD_HIDDEN: he unlocked the screen
            String p = e.getPackageName();
            if (p == null) continue;                                    // some system events (new on Android 16) carry no app name
            String key = p + "/" + e.getClassName();
            if (t == RESUMED) {
                open.put(key, e.getTimeStamp());
                if (!p.equals(prevPkg) && !skip(p, own)) { Integer n = opens.get(p); opens.put(p, (n == null ? 0 : n) + 1); }
                prevPkg = p;
            } else if (t == PAUSED) {
                Long s0 = open.remove(key);
                if (s0 != null && !skip(p, own)) { add(fg, p, e.getTimeStamp() - s0); mark(used, start, s0, e.getTimeStamp()); }
            }
        }
        long stop = Math.min(end, System.currentTimeMillis()), newest = 0;
        String cur = null;
        for (Map.Entry<String, Long> o : open.entrySet()) {
            String p = o.getKey().split("/")[0];
            if (skip(p, own)) continue;
            add(fg, p, stop - o.getValue());
            mark(used, start, o.getValue(), stop);
            if (o.getValue() > newest) { newest = o.getValue(); cur = p; }
        }
        if (nowOut != null && cur != null && end >= System.currentTimeMillis() - 1000) {
            JSONObject n = new JSONObject();
            n.put("p", cur);
            n.put("since", newest);
            nowOut[0] = n;
            if (!labels.has(cur)) labels.put(cur, label(pm, cur));
        }
        JSONObject apps = new JSONObject(), op = new JSONObject();
        long total = 0;
        for (Map.Entry<String, Long> x : fg.entrySet()) {
            String p = x.getKey();
            long min = Math.round(x.getValue() / 60000.0);
            if (min < 1) continue;
            apps.put(p, min);
            total += min;
            Integer n = opens.get(p);
            if (n != null) op.put(p, n);
            if (!labels.has(p)) labels.put(p, label(pm, p));
            if (!cats.has(p)) cats.put(p, cat(pm, p));
        }
        JSONArray hours = new JSONArray();
        int first = -1, last = -1, night = 0;
        for (int h = 0; h < 24; h++) {
            int m = 0;
            for (int k = h * 60; k < h * 60 + 60; k++) if (used[k]) {
                m++;
                if (first < 0) first = k;
                last = k;
                if (nightOn && (nightFrom <= nightTo ? k >= nightFrom && k < nightTo : k >= nightFrom || k < nightTo)) night++;
            }
            hours.put(m);
        }
        JSONObject day = new JSONObject();
        day.put("total", total);
        day.put("apps", apps);
        day.put("opens", op);
        day.put("hours", hours);
        day.put("pickups", pickups);
        day.put("night", night);
        if (first >= 0) {
            day.put("first", String.format(Locale.US, "%02d:%02d", first / 60, first % 60));
            day.put("last", String.format(Locale.US, "%02d:%02d", last / 60, last % 60));
        }
        return day;
    }

    private static void mark(boolean[] used, long dayStart, long a, long b) {
        int from = (int) Math.max(0, (a - dayStart) / 60000), to = (int) Math.min(1440, (b - dayStart + 59_999) / 60000);
        for (int k = from; k < to; k++) used[k] = true;
    }

    /** log/usage.json: today in detail and the 6 days before (Mom's and Dad's 📊 Phone usage). */
    static void report(Context c) {
        SharedPreferences up = Prefs.p(c);
        String t0 = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
        if (!hasAccess(c)) { up.edit().putString("usageNote", t0 + " no Usage access").apply(); return; }
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            JSONObject days = new JSONObject(), labels = new JSONObject(), cats = new JSONObject();
            int nf = 23 * 60 + 10, nt = 6 * 60 + 10;
            boolean on = false;
            try {
                JSONObject cfg = new JSONObject(Prefs.p(c).getString("cfg", "{}"));
                JSONObject ctl = cfg.optJSONObject("control"), n = ctl == null ? null : ctl.optJSONObject("night");
                if (n != null) {
                    on = n.optBoolean("on", false);
                    nf = Checker.hm(n.optString("from", "23:10"));
                    nt = Checker.hm(n.optString("to", "06:10"));
                }
            } catch (Exception ignored) {
            }
            JSONObject[] now = new JSONObject[1];
            for (int d = 0; d < 7; d++) {
                long a = midnight(d), b = d == 0 ? System.currentTimeMillis() : midnight(d - 1);
                days.put(f.format(new Date(a)), dayDetail(c, a, b, nf, nt, on, labels, cats, d == 0 ? now : null));
            }
            archive(c, f, days, labels, cats);
            JSONObject body = new JSONObject();
            body.put("at", System.currentTimeMillis());
            body.put("v", 2);
            body.put("days", days);
            body.put("labels", labels);
            body.put("cats", cats);
            PowerManager pw = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (now[0] != null && (pw == null || pw.isInteractive())) body.put("now", now[0]);
            String tok = Prefs.get(c, "token"), url = Checker.base(c) + "log/usage.json";
            String cur = Net.get(url, tok, "application/vnd.github+json");
            String sha = cur == null ? null : new JSONObject(cur).optString("sha", null);
            JSONObject req = new JSONObject();
            req.put("message", "usage");
            req.put("content", Base64.encodeToString(body.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            if (sha != null && !sha.isEmpty()) req.put("sha", sha);
            byte[] raw = body.toString().getBytes(StandardCharsets.UTF_8);
            int code = Net.put(url, tok, req.toString());
            up.edit().putString("usageNote", t0 + (code < 300 ? " sent " + (raw.length / 1024) + " KB" : " GitHub refused: HTTP " + code)).apply();
        } catch (Throwable e) {                                   // 📋 shown in Dad's desk and the remotes, so we can see what went wrong
            up.edit().putString("usageNote", t0 + " error: " + e.getClass().getSimpleName() + " " + e.getMessage()).apply();
        }
    }

    /** 📚 Five years of history: once a day the finished days go into log/usage-YYYY.json (one file per year). */
    private static void archive(Context c, SimpleDateFormat f, JSONObject days, JSONObject labels, JSONObject cats) {
        SharedPreferences p = Prefs.p(c);
        String today = f.format(new Date());
        if (today.equals(p.getString("archDay", ""))) return;
        try {
            String tok = Prefs.get(c, "token");
            Map<String, JSONObject> years = new HashMap<>();
            java.util.Iterator<String> it = days.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k.equals(today)) continue;
                String y = k.substring(0, 4);
                JSONObject yd = years.get(y);
                if (yd == null) years.put(y, yd = new JSONObject());
                yd.put(k, days.getJSONObject(k));
            }
            for (Map.Entry<String, JSONObject> e : years.entrySet()) {
                String url = Checker.base(c) + "log/usage-" + e.getKey() + ".json";
                String meta = Net.get(url, tok, "application/vnd.github+json");
                String sha = meta == null ? null : new JSONObject(meta).optString("sha", null);
                String raw = meta == null ? null : Net.get(url, tok, "application/vnd.github.raw+json");
                JSONObject arch = raw == null ? new JSONObject() : new JSONObject(raw);
                JSONObject ad = arch.optJSONObject("days");
                if (ad == null) arch.put("days", ad = new JSONObject());
                JSONObject al = arch.optJSONObject("labels");
                if (al == null) arch.put("labels", al = new JSONObject());
                JSONObject ac = arch.optJSONObject("cats");
                if (ac == null) arch.put("cats", ac = new JSONObject());
                java.util.Iterator<String> di = e.getValue().keys();
                while (di.hasNext()) { String k = di.next(); ad.put(k, e.getValue().getJSONObject(k)); }
                java.util.Iterator<String> li = labels.keys();
                while (li.hasNext()) { String k = li.next(); al.put(k, labels.optString(k)); }
                java.util.Iterator<String> ci = cats.keys();
                while (ci.hasNext()) { String k = ci.next(); ac.put(k, cats.optString(k)); }
                arch.put("year", e.getKey());
                JSONObject req = new JSONObject();
                req.put("message", "usage history " + e.getKey());
                req.put("content", Base64.encodeToString(arch.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
                if (sha != null && !sha.isEmpty()) req.put("sha", sha);
                if (Net.put(url, tok, req.toString()) >= 300) return;
            }
            p.edit().putString("archDay", today).apply();
        } catch (Exception ignored) {
        }
    }

    static SharedPreferences p(Context c) {
        return Prefs.p(c);
    }
}
