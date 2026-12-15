package com.wordshredder.guard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * ⛔ Mom's / Dad's punishment that runs now (same rules as the apps): its minutes pause during sleep time.
 * 🎲 Random activation: a waiting punishment with a secret time (due) starts by itself then, after a running one, one at a time
 * (Word Shredder punSched / punNow: keep them equal).
 */
final class Pun {
    private Pun() {}

    private static JSONObject night(JSONObject cfg) {
        JSONObject ctl = cfg.optJSONObject("control");
        return ctl == null ? null : ctl.optJSONObject("night");
    }

    private static boolean asleep(JSONObject night, Calendar k, long x) {
        k.setTimeInMillis(x);
        return Control.asleepAt(night, k.get(Calendar.DAY_OF_WEEK) - 1, k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE));
    }

    /** Milliseconds between a and b that are not in sleep time. */
    static long awakeMs(long a, long b, JSONObject night) {
        if (b <= a) return 0;
        if (night == null || !night.optBoolean("on", false)) return b - a;
        long ms = 0;
        Calendar k = Calendar.getInstance();
        for (long x = a; x < b; ) {
            boolean sl = asleep(night, k, x);
            long next = Math.min(b, x - (k.get(Calendar.SECOND) * 1000L + k.get(Calendar.MILLISECOND)) + 60_000L);
            if (!sl) ms += next - x;
            x = next;
        }
        return ms;
    }

    /** When ms of awake time after from have passed. */
    static long awakeEnd(long from, long ms, JSONObject night) {
        if (night == null || !night.optBoolean("on", false)) return from + ms;
        Calendar k = Calendar.getInstance();
        long x = from, left = ms;
        for (int i = 0; i < 400_000 && left > 0; i++) {
            boolean sl = asleep(night, k, x);
            long next = x - (k.get(Calendar.SECOND) * 1000L + k.get(Calendar.MILLISECOND)) + 60_000L;
            if (!sl) {
                if (next - x >= left) return x + left;
                left -= next - x;
            }
            x = next;
        }
        return x;
    }

    private static JSONObject find(JSONArray puns, String id) {
        for (int j = 0; j < puns.length(); j++) {
            JSONObject p = puns.optJSONObject(j);
            if (p != null && id.equals(p.optString("id"))) return p;
        }
        return null;
    }

    /** The real run now: {p…, by, left} of its current punishment, or null when none runs. */
    private static JSONObject running(JSONObject cfg, long now) throws Exception {
        JSONObject run = cfg.optJSONObject("punRun");
        JSONArray puns = cfg.optJSONArray("puns");
        if (run == null || puns == null) return null;
        JSONArray ids = run.optJSONArray("ids");
        if (ids == null || ids.length() == 0) return null;
        long el = awakeMs(run.optLong("from", 0), now, night(cfg)), acc = 0, total = 0;
        JSONObject cur = null;
        for (int i = 0; i < ids.length(); i++) {
            JSONObject p = find(puns, ids.optString(i));
            if (p == null) continue;
            total += p.optLong("min", 0) * 60_000L;
            if (cur == null && el < total) cur = p;
        }
        if (cur == null) return null;
        return new JSONObject(cur.toString()).put("by", run.optString("owner", "Dad")).put("left", total - el);
    }

    /** 🎲 The random-time punishment that runs now: {p…, by, left}, or null. */
    private static JSONObject sched(JSONObject cfg, long now) throws Exception {
        JSONArray puns = cfg.optJSONArray("puns");
        if (puns == null) return null;
        List<JSONObject> list = new ArrayList<>();
        for (int j = 0; j < puns.length(); j++) {
            JSONObject p = puns.optJSONObject(j);
            if (p != null && "wait".equals(p.optString("st")) && p.optLong("due", 0) > 0 && p.optLong("due", 0) <= now) list.add(p);
        }
        if (list.isEmpty()) return null;
        list.sort((a, b) -> {
            int c = Long.compare(a.optLong("due"), b.optLong("due"));
            return c != 0 ? c : a.optString("id").compareTo(b.optString("id"));
        });
        JSONObject night = night(cfg), run = cfg.optJSONObject("punRun");
        long t = 0;
        JSONArray ids = run == null ? null : run.optJSONArray("ids");
        if (ids != null && ids.length() > 0) {
            long tot = 0;
            for (int i = 0; i < ids.length(); i++) {
                JSONObject p = find(puns, ids.optString(i));
                if (p != null) tot += p.optLong("min", 0) * 60_000L;
            }
            t = awakeEnd(run.optLong("from", 0), tot, night);
        }
        for (JSONObject p : list) {
            long from = Math.max(p.optLong("due"), t);
            if (from > now) break;
            long ms = p.optLong("min", 0) * 60_000L, end = awakeEnd(from, ms, night);
            if (end > now) return new JSONObject(p.toString()).put("by", p.optString("owner", "Dad")).put("left", ms - awakeMs(from, now, night));
            t = end;
        }
        return null;
    }

    /** ⏱ Milliseconds left of the whole run (all its punishments, sleep time not counted), or 0 when none runs. Slow for long runs: not every tick. */
    static long left(JSONObject cfg) {
        JSONObject p = current(cfg);
        return p == null ? 0 : Math.max(0, p.optLong("left", 0));
    }

    /** "Mom's punishment: Argue with mom", or null when no punishment runs. */
    static String why(JSONObject cfg) {
        JSONObject p = current(cfg);
        return p == null ? null : p.optString("by", "Dad") + "'s punishment: " + p.optString("name", "");
    }

    /** The punishment that runs now ({id, type, name, owner, min, …} + by = who gave the run, left = ms left of the run), or null. */
    static JSONObject current(JSONObject cfg) {
        return current(cfg, System.currentTimeMillis());
    }

    /** The same at a given time (the build's parity test with Word Shredder: tools/Parity.java). */
    static JSONObject current(JSONObject cfg, long now) {
        if (cfg == null) return null;
        try {
            JSONObject p = running(cfg, now);
            return p != null ? p : sched(cfg, now);
        } catch (Exception ignored) {
        }
        return null;
    }
}
