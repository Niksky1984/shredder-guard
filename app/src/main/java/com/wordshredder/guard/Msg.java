package com.wordshredder.guard;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** 💬 Messages from Mom / Dad (rules.json → msgs): Guard shows each new one once, over any app, with its GIF / MP4. */
final class Msg {
    private Msg() {}

    /** The oldest message he has not seen yet (at most 12 hours old), or null. */
    static JSONObject next(Context c, JSONObject cfg) {
        JSONArray a = cfg == null ? null : cfg.optJSONArray("msgs");
        if (a == null || a.length() == 0) return null;
        SharedPreferences p = Prefs.p(c);
        long now = System.currentTimeMillis(), seen = p.getLong("msgSeen", -1);
        if (seen < 0) {                                   // first time: only the last half hour counts
            seen = now - 30 * 60_000L;
            p.edit().putLong("msgSeen", seen).apply();
        }
        for (int i = 0; i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            if (m == null) continue;
            long at = m.optLong("at", 0);
            if (at > seen && now - at < 12 * 3_600_000L) return m;
        }
        return null;
    }

    /** ⏰ Last chance (penalties for missed sessions): N minutes before an open session closes, Guard itself warns him.
        Same rule as penWarn in wordshredder shared.js; done here because GitHub's robot runs only every few hours.
        Not when: penalties off, warn 0, before pen.from, day excused, a session is running, the slot is done, or the robot already warned (cfg.penWarned). */
    static JSONObject warn(Context c, Checker.Status s) {
        try {
            JSONObject cfg = s.cfg, pen = cfg == null ? null : cfg.optJSONObject("pen");
            if (pen == null || !pen.optBoolean("on", false) || s.excused || s.running) return null;
            int warn = pen.optInt("warn", 40);
            String today = Checker.today(), from = pen.optString("from", "");
            if (warn <= 0 || (!from.isEmpty() && today.compareTo(from) < 0)) return null;
            JSONArray slots = cfg.optJSONArray("slots");
            if (slots == null) return null;
            JSONObject pw = cfg.optJSONObject("penWarned");
            JSONArray robot = pw == null ? null : pw.optJSONArray(today);
            SharedPreferences p = Prefs.p(c);
            String mine = p.getString("penWarnedLocal", "");                     // "2026-12-20:0,2"
            for (int i = 0; i < slots.length(); i++) {
                JSONObject sl = slots.optJSONObject(i);
                if (sl == null || s.done.contains(i)) continue;
                int fm = Checker.hm(sl.optString("from", "00:00")), to = Checker.hm(sl.optString("to", "23:59")), left = to - s.minute;
                if (s.minute < fm || left <= 0 || left > warn) continue;
                boolean already = false;
                for (int k = 0; robot != null && k < robot.length(); k++) if (robot.optInt(k, -1) == i) already = true;
                if (already || (mine.startsWith(today + ":") && ("," + mine.substring(today.length() + 1) + ",").contains("," + i + ","))) continue;
                JSONObject m = new JSONObject();
                m.put("kind", "msg").put("local", true).put("day", today).put("slot", i).put("by", pen.optString("owner", "Dad"))
                 .put("title", "\u23f0 Last chance: " + sl.optString("from") + "\u2013" + sl.optString("to") + " session")
                 .put("text", "It closes at " + sl.optString("to") + " and it is not done yet. Miss it = a penalty tomorrow. Open Word Shredder now!");
                return m;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** The ⏰ warning was on screen: not again for this slot today. */
    static void warned(Context c, JSONObject m) {
        SharedPreferences p = Prefs.p(c);
        String day = m.optString("day"), mine = p.getString("penWarnedLocal", "");
        p.edit().putString("penWarnedLocal", (mine.startsWith(day + ":") ? mine + "," : day + ":") + m.optInt("slot")).apply();
    }

    static void seen(Context c, JSONObject m) {
        SharedPreferences p = Prefs.p(c);
        p.edit().putLong("msgSeen", Math.max(p.getLong("msgSeen", 0), m.optLong("at", 0))).apply();
    }

    static boolean isVideo(String url) {
        String u = url.toLowerCase();
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        return u.endsWith(".mp4") || u.endsWith(".webm") || u.endsWith(".mov");
    }

    /** Downloads the animation once (kept in the cache); null when there is none or no internet. */
    static File media(Context c, JSONObject m) {
        String url = m.optString("url", "");
        if (url.isEmpty()) return null;
        String path = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        int dot = path.lastIndexOf('.');
        String ext = dot > path.lastIndexOf('/') ? path.substring(dot) : ".bin";
        File dir = new File(c.getCacheDir(), "msg");
        if (!dir.exists()) dir.mkdirs();
        File f = new File(dir, Integer.toHexString(url.hashCode()) + ext);
        if (f.exists() && f.length() > 0) return f;
        try {
            Net.download(url, f);
            return f.length() > 0 ? f : null;
        } catch (Exception e) {
            if (f.exists()) f.delete();
            return null;
        }
    }
}
