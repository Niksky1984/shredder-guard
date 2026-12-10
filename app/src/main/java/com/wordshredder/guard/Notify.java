package com.wordshredder.guard;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 🔔 Alerts on Mom's and Dad's phones through the free ntfy app (Dad's desk → Setup → 6). Run off the main thread. */
final class Notify {
    private Notify() {}

    static void post(Context c, String ev, String title, String msg, String tag, int priority) {
        try {
            String x = Prefs.p(c).getString("cfg", "");
            if (x.isEmpty()) return;
            JSONObject n = new JSONObject(x).optJSONObject("notify");
            if (n == null || !n.optBoolean("on", false) || n.optString("topic", "").isEmpty()) return;
            JSONObject evs = n.optJSONObject("ev");
            if (evs != null && !evs.optBoolean(ev, true)) return;
            JSONObject body = new JSONObject();
            body.put("topic", n.optString("topic"));
            body.put("title", title);
            body.put("message", msg);
            body.put("priority", priority);
            JSONArray tags = new JSONArray();
            tags.put(tag);
            body.put("tags", tags);
            HttpURLConnection h = (HttpURLConnection) new URL(n.optString("server", "https://ntfy.sh")).openConnection();
            h.setConnectTimeout(15000);
            h.setReadTimeout(15000);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = h.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            h.getResponseCode();
            h.disconnect();
        } catch (Exception ignored) {
        }
    }

    /** ❌ a session window ended and that session was not done: tell Mom and Dad once. */
    static void missed(Context c, Checker.Status s) {
        if (s == null || s.cfg == null || s.excused) return;
        JSONArray slots = s.cfg.optJSONArray("slots");
        if (slots == null) return;
        SharedPreferences p = Prefs.p(c);
        String today = Checker.today(), name = s.cfg.optString("name", "He");
        for (int i = 0; i < slots.length(); i++) {
            JSONObject sl = slots.optJSONObject(i);
            if (sl == null || s.done.contains(i)) continue;
            String from = sl.optString("from", "00:00"), to = sl.optString("to", "23:59");
            String key = "missed:" + today + ":" + i;
            if (s.minute > Checker.hm(to) && !p.getBoolean(key, false)) {
                p.edit().putBoolean(key, true).apply();
                post(c, "missed", "❌ " + name + " missed a session", "The " + from + "–" + to + " session was not done.", "x", 4);
            }
        }
    }
}
