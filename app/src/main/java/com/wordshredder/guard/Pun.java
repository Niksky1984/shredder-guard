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
        int f = Checker.hm(night.optString("from", "23:10")), t = Checker.hm(night.optString("to", "06:10"));
        long ms = 0;
        Calendar k = Calendar.getInstance();
        for (long x = a; x < b; ) {
            k.setTimeInMillis(x);
            int m = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
            boolean asleep = f <= t ? m >= f && m < t : m >= f || m < t;
            long next = Math.min(b, x - (k.get(Calendar.SECOND) * 1000L + k.get(Calendar.MILLISECOND)) + 60_000L);
            if (!asleep) ms += next - x;
            x = next;
        }
        return ms;
    }

    /** "Mom's punishment: Argue with mom", or null when no punishment runs. */
    static String why(JSONObject cfg) {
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
                    if (el < acc) return run.optString("owner", "Dad") + "'s punishment: " + p.optString("name", "");
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
