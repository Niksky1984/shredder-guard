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
