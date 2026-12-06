package com.wordshredder.guard;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/** Setup (from Dad's code) and small state, kept in SharedPreferences. */
final class Prefs {
    private Prefs() {}

    static SharedPreferences p(Context c) {
        return c.getSharedPreferences("guard", Context.MODE_PRIVATE);
    }

    static boolean configured(Context c) {
        return !p(c).getString("token", "").isEmpty();
    }

    /** Code from Dad's desk: "WSG1:" + base64(JSON {o, t, r, s, p, a?}). Returns an error text, or null when saved. */
    static String saveCode(Context c, String code) {
        try {
            String s = code.trim();
            if (!s.startsWith("WSG1:")) return "This is not a Guard code. It starts with WSG1:";
            byte[] raw = Base64.decode(s.substring(5).trim(), Base64.DEFAULT);
            JSONObject j = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            String site = j.getString("s");
            if (!site.endsWith("/")) site = site + "/";
            p(c).edit()
                .putString("owner", j.getString("o"))
                .putString("token", j.getString("t"))
                .putString("repo", j.optString("r", "wordshredder-data"))
                .putString("site", site)
                .putString("pin", j.optString("p", ""))
                .putString("api", j.optString("a", "https://api.github.com"))
                .apply();
            return null;
        } catch (Exception e) {
            return "The code could not be read. Copy it again from Dad's desk.";
        }
    }

    static void clear(Context c) {
        p(c).edit().clear().apply();
    }

    static String get(Context c, String k) {
        return p(c).getString(k, "");
    }
}
