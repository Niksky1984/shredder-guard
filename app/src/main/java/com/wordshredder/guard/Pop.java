package com.wordshredder.guard;

import org.json.JSONObject;

/**
 * 🪟 How each pop-up behaves (Dad's desk → 📱 Phone → Pop-ups, or the parent remote): rules.json → pop.{kind}.
 * The defaults are exactly how Guard behaved before 3.1, so nothing changes until Mom or Dad change a setting.
 * The same table is in admin.html, parent.html and index.html (POP_DEF): keep them equal.
 */
final class Pop {
    boolean on, loop, sound;
    String stay;     // clip = until the video ends · secs = for a set time · whole = as long as the night / lock / punishment lasts · close = until it is closed
    String close;    // none = he can't · ok = OK button · pin = parent PIN (the Guard PIN)
    String again;    // night / lock / punishment only: never · screen = each time the screen turns on · every = every N minutes
    int secs, okSec, every;   // okSec -1 = after the video

    static boolean isState(String kind) {
        return "night".equals(kind) || "lock".equals(kind) || "pun".equals(kind);
    }

    private static Pop def(String kind) {
        Pop p = new Pop();
        p.on = true; p.stay = "clip"; p.secs = 30; p.close = "none"; p.okSec = 3; p.again = "never"; p.every = 15; p.loop = false; p.sound = true;
        switch (kind) {
            case "night": p.secs = 1800; p.okSec = 5; break;
            case "morning": p.secs = 10; break;
            case "lock": p.on = false; p.stay = "secs"; p.secs = 60; p.okSec = 5; p.again = "screen"; p.loop = true; p.sound = false; break;
            case "pun": p.on = false; p.stay = "secs"; p.secs = 60; p.okSec = 5; p.again = "screen"; p.loop = true; break;
            case "alert": p.stay = "close"; p.secs = 60; p.close = "ok"; p.okSec = -1; break;
            case "msg": p.stay = "close"; p.secs = 20; p.close = "ok"; p.okSec = 3; p.loop = true; break;
            default: break;   // yeti, cheat
        }
        return p;
    }

    static Pop of(JSONObject cfg, String kind) {
        Pop p = def(kind);
        JSONObject all = cfg == null ? null : cfg.optJSONObject("pop");
        JSONObject o = all == null ? null : all.optJSONObject(kind);
        if (o != null) {
            p.on = o.optBoolean("on", p.on);
            p.stay = o.optString("stay", p.stay);
            p.secs = Math.max(3, Math.min(24 * 3600, o.optInt("secs", p.secs)));
            p.close = o.optString("close", p.close);
            p.okSec = Math.max(-1, Math.min(600, o.optInt("okSec", p.okSec)));
            p.again = o.optString("again", p.again);
            p.every = Math.max(1, Math.min(600, o.optInt("every", p.every)));
            p.loop = o.optBoolean("loop", p.loop);
            p.sound = o.optBoolean("sound", p.sound);
        }
        if ("whole".equals(p.stay) && !isState(kind)) p.stay = "close";
        if ("close".equals(p.stay) && "none".equals(p.close)) p.close = "ok";      // "until he closes it" needs a way to close it
        if (!isState(kind)) p.again = "never";
        return p;
    }

    /** Short windows may keep the screen on while they play; long ones let the screen go off (battery). */
    boolean shortWindow() {
        return "clip".equals(stay) || ("secs".equals(stay) && secs <= 60);
    }
}
