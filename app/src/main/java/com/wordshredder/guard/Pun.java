package com.wordshredder.guard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/** ⛔ Mom's / Dad's punishment that runs now (same rules as the apps): its minutes pause during sleep time. */
final class Pun {
    private Pun() {}

    /** Milliseconds between a and b that are not in sleep time. */
    static long awakeMs(long a, long b, JSONObject night) {
        if (b <= a) return 0;
        if (night == null || !night.optBoolean("on", false)) return b - a;
        long ms = 0;
        Calendar k = Calendar.getInstance();
        for (long x = a; x < b; ) {
            k.setTimeInMillis(x);
            int m = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
            boolean asleep = Control.asleepAt(night, k.get(Calendar.DAY_OF_WEEK) - 1, m);
            long next = Math.min(b, x - (k.get(Calendar.SECOND) * 1000L + k.get(Calendar.MILLISECOND)) + 60_000L);
            if (!asleep) ms += next - x;
            x = next;
        }
        return ms;
    }

    /** ⏱ Milliseconds left of the whole run (all its punishments, sleep time not counted), or 0 when none runs. Slow for long runs: not every tick. */
    static long left(JSONObject cfg) {
        if (cfg == null) return 0;
        try {
            JSONObject run = cfg.optJSONObject("punRun");
            if (run == null) return 0;
            JSONArray ids = run.optJSONArray("ids"), puns = cfg.optJSONArray("puns");
            if (ids == null || puns == null) return 0;
            long total = 0;
            for (int i = 0; i < ids.length(); i++)
                for (int j = 0; j < puns.length(); j++) {
                    JSONObject p = puns.optJSONObject(j);
                    if (p != null && ids.optString(i).equals(p.optString("id"))) total += p.optLong("min", 0) * 60_000L;
                }
            JSONObject ctl = cfg.optJSONObject("control");
            JSONObject night = ctl == null ? null : ctl.optJSONObject("night");
            return Math.max(0, total - awakeMs(run.optLong("from", 0), System.currentTimeMillis(), night));
        } catch (Exception e) {
            return 0;
        }
    }

    /** "Mom's punishment: Argue with mom", or null when no punishment runs. */
    static String why(JSONObject cfg) {
        JSONObject p = current(cfg);
        return p == null ? null : p.optString("by", "Dad") + "'s punishment: " + p.optString("name", "");
    }

    /** The punishment that runs now ({id, type, name, owner, min, …} + by = who gave the run), or null. */
    static JSONObject current(JSONObject cfg) {
        if (cfg == null) return null;
        try {
            JSONObject run = cfg.optJSONObject("punRun");
            if (run == null) return null;
            JSONArray ids = run.optJSONArray("ids"), puns = cfg.optJSONArray("puns");
            if (ids == null || puns == null) return null;
            JSONObject ctl = cfg.optJSONObject("control");
            JSONObject night = ctl == null ? null : ctl.optJSONObject("night");
            long el = awakeMs(run.optLong("from", 0), System.currentTimeMillis(), night), acc = 0;
            for (int i = 0; i < ids.length(); i++) {
                String id = ids.optString(i);
                for (int j = 0; j < puns.length(); j++) {
                    JSONObject p = puns.optJSONObject(j);
                    if (p == null || !id.equals(p.optString("id"))) continue;
                    acc += p.optLong("min", 0) * 60_000L;
                    if (el < acc) return new JSONObject(p.toString()).put("by", run.optString("owner", "Dad"));
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
