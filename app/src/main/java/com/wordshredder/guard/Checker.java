package com.wordshredder.guard;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Reads Dad's rules and today's sessions from his private repo (the same files Word Shredder writes)
 * and decides whether it is "English time": a session window is open, that session is not counted yet,
 * no session is running right now, alerts are on and the day is not excused.
 */
final class Checker {
    private Checker() {}

    static final String VERSION = "3.7";
    private static final String RAW = "application/vnd.github.raw+json";

    static final class Status {
        boolean net;          // this check reached GitHub
        boolean alertOn;      // Dad switched alerts on
        boolean due;          // show the alert now (if the interval has passed)
        boolean running;      // a session is running on the phone
        boolean hot;          // inside or close to a session window: check every minute
        int every = 7;        // minutes between alerts
        int slotsTotal;
        int slotsDone;
        String note = "";
        JSONObject cfg;       // Dad's rules (signed in Dad's desk), for phone control
        Set<Integer> done = new HashSet<>();
        boolean excused;
        int minute;           // minutes since midnight, now
        int englishMin;       // 🎮 English minutes today (sessions that counted)
        int gameMin = -1;     // 🎮 minutes today in apps that follow the rules (-1 = unknown, no Usage access)
    }

    static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    static String base(Context c) {
        return Prefs.get(c, "api") + "/repos/" + Prefs.get(c, "owner") + "/" + Prefs.get(c, "repo") + "/contents/";
    }

    static int hm(String s) {
        try {
            String[] a = s.split(":");
            return Integer.parseInt(a[0].trim()) * 60 + (a.length > 1 ? Integer.parseInt(a[1].trim()) : 0);
        } catch (Exception e) {
            return 0;
        }
    }

    static Status check(Context c) {
        Status s = new Status();
        if (!Prefs.configured(c)) return s;
        SharedPreferences p = Prefs.p(c);
        String tok = Prefs.get(c, "token"), base = base(c), today = today(), month = today.substring(0, 7);
        JSONObject cfg = null;
        JSONArray log = null;
        long liveUntil = 0;
        try {
            String rules = Net.get(base + "rules.json", tok, RAW);
            if (rules != null) {
                JSONObject f = new JSONObject(rules);
                cfg = new JSONObject(f.getString("text"));
                p.edit().putString("cfg", cfg.toString()).apply();
            }
            String l = Net.get(base + "log/sessions-" + month + ".json", tok, RAW);
            log = l == null ? new JSONArray() : new JSONArray(l);
            p.edit().putString("log", log.toString()).putString("logMonth", month).apply();
            String live = Net.get(base + "log/live.json", tok, RAW);
            if (live != null) liveUntil = new JSONObject(live).optLong("until", 0);
            s.net = true;
            p.edit().putLong("lastNet", System.currentTimeMillis()).apply();
        } catch (Exception e) {
            s.note = "No internet: using the last rules it saw";
        }
        try {   // offline: the last copy it saw (so turning off the internet does not stop the alerts)
            if (cfg == null) {
                String x = p.getString("cfg", "");
                if (!x.isEmpty()) cfg = new JSONObject(x);
            }
            if (log == null) {
                String x = p.getString("log", "");
                log = !x.isEmpty() && month.equals(p.getString("logMonth", "")) ? new JSONArray(x) : new JSONArray();
            }
        } catch (Exception e) {
            log = new JSONArray();
        }
        if (cfg == null) {
            s.note = "Waiting for Dad's rules";
            return s;
        }
        JSONObject a = cfg.optJSONObject("alert");
        s.alertOn = a != null && a.optBoolean("on", false);
        s.every = Math.max(3, a == null ? 7 : a.optInt("every", 7));
        int delay = a == null ? 0 : Math.max(0, a.optInt("delay", 0));
        JSONObject exc = cfg.optJSONObject("excused");
        boolean excused = exc != null && exc.has(today);
        s.cfg = cfg;
        s.excused = excused;
        s.running = liveUntil > System.currentTimeMillis();

        // 🗂 session plan (Word Shredder 2.16, shared.js planOn): from plan.from a session counts only when all its tasks are done; Word Shredder then logs {kind: "slot", slot}
        JSONObject plan = cfg.optJSONObject("plan");
        String planFrom = plan == null ? "" : plan.optString("from", "");
        boolean planOn = plan != null && plan.optBoolean("on", false) && (planFrom.isEmpty() || today.compareTo(planFrom) >= 0);
        Set<Integer> done = new HashSet<>();
        for (int i = 0; i < log.length(); i++) {
            JSONObject r = log.optJSONObject(i);
            if (r == null) continue;
            if (today.equals(r.optString("day")) && r.optBoolean("ok", false) && r.optInt("slot", -1) >= 0 && (planOn ? "slot".equals(r.optString("kind", "")) : !r.has("kind"))) done.add(r.optInt("slot"));
            String kind = r.optString("kind", "");
            if (today.equals(r.optString("day")) && r.optBoolean("ok", false) && !r.optBoolean("quit", false) && !"exam".equals(kind) && !"spot".equals(kind))
                s.englishMin += (int) Math.min(60, Math.round((r.optLong("end", 0) - r.optLong("start", 0)) / 60000.0));
        }
        JSONArray slots = cfg.optJSONArray("slots");
        s.slotsTotal = slots == null ? 0 : slots.length();
        s.slotsDone = done.size();
        s.done = done;
        Calendar now = Calendar.getInstance();
        int m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        s.minute = m;
        boolean open = false;
        if (slots != null) {
            for (int i = 0; i < slots.length(); i++) {
                JSONObject sl = slots.optJSONObject(i);
                if (sl == null) continue;
                int from = hm(sl.optString("from", "00:00")), to = hm(sl.optString("to", "23:59"));
                if (m >= from - 15 && m <= to) s.hot = true;
                if (!done.contains(i) && m >= from + delay && m <= to) open = true;
            }
        }
        s.due = open && s.alertOn && !excused && !s.running;
        if (Usage.hasAccess(c)) s.gameMin = Usage.minutesToday(c, Control.rulesApps(c, cfg));
        if (excused) s.note = "Day excused by Dad";
        return s;
    }

    /** Tells Dad's desk that Guard is alive (log/guard.json). */
    static void heartbeat(Context c, boolean overlay, boolean battery, boolean owner, String lockWhy) {
        try {
            String tok = Prefs.get(c, "token"), url = base(c) + "log/guard.json", today = today();
            String cur = Net.get(url, tok, "application/vnd.github+json");
            String sha = cur == null ? null : new JSONObject(cur).optString("sha", null);
            SharedPreferences p = Prefs.p(c);
            JSONObject body = new JSONObject();
            body.put("at", System.currentTimeMillis());
            body.put("day", today);
            body.put("alerts", today.equals(p.getString("alertDay", "")) ? p.getInt("alerts", 0) : 0);
            body.put("overlay", overlay);
            body.put("battery", battery);
            body.put("v", VERSION);
            body.put("owner", owner);
            body.put("usage", Usage.hasAccess(c));
            body.put("usageNote", p.getString("usageNote", "not yet"));
            body.put("updNote", p.getString("updNote", ""));
            body.put("gameMin", p.getInt("gameMin", -1));
            body.put("englishMin", p.getInt("englishMin", 0));
            try {
                body.put("cheats", new org.json.JSONArray(p.getString("cheats", "[]")));
            } catch (Exception ignored) {
            }
            body.put("locked", lockWhy != null);
            if (lockWhy != null) body.put("why", lockWhy);
            JSONObject req = new JSONObject();
            req.put("message", "guard");
            req.put("content", Base64.encodeToString(body.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            if (sha != null && !sha.isEmpty()) req.put("sha", sha);
            Net.put(url, tok, req.toString());
        } catch (Exception ignored) {
        }
    }

    /** Downloads Dad's videos from Studio → Media when they are new or changed: 🚨 alert, 🧊 yeti (blocked app), 🚫 cheat, 🌙 ☀️, 🔒 LOCK ON, ⛔ punishment: locked. */
    static void syncVideo(Context c) {
        try {
            String site = Prefs.get(c, "site");
            String w = Net.get(site + "content/words.json", null, null);
            if (w == null) return;
            JSONObject media = new JSONObject(w).optJSONObject("media");
            SharedPreferences p = Prefs.p(c);
            try {   // 🖼️ which clips get the screen border (Studio → Media)
                JSONObject bf = media == null ? null : media.optJSONObject("borderFor");
                p.edit().putString("borderFor", bf == null ? "" : bf.toString()).apply();
            } catch (Exception ignored) {
            }
            try {   // ⛔ punishment types (Studio → Punishments): their videos for the punishment window
                org.json.JSONArray pt = media == null ? null : media.optJSONArray("punish");
                p.edit().putString("punTypes", pt == null ? "[]" : pt.toString()).apply();
            } catch (Exception ignored) {
            }
            for (String key : new String[]{"alert", "yeti", "cheat", "goodnight", "goodmorning", "border", "lock_on", "mom_pun_on", "dad_pun_on", "mom_pun_off", "dad_pun_off", "clock"}) {   // ⏱ clock = the punishment clock's frame (Studio)
                String path = media == null ? "" : media.optString(key, "");
                File f = new File(c.getFilesDir(), "border".equals(key) || "clock".equals(key) ? key + ".img" : key + ".mp4");
                String pk = "alert".equals(key) ? "video" : "video_" + key;
                try {
                    if (path.isEmpty()) {
                        if (f.exists()) f.delete();
                        p.edit().putString(pk, "").apply();
                        continue;
                    }
                    if (path.equals(p.getString(pk, "")) && f.exists()) continue;
                    Net.download(site + path, f);
                    p.edit().putString(pk, path).apply();
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }
}
