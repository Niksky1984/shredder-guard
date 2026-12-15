package com.wordshredder.guard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 🧪 Parity test (run by the build before the APK): Guard must find the same punishment, with the same time left,
 * as Word Shredder's pages (shared.js) for every case in wordshredder/tools/parity-cases.json. A difference stops the build,
 * so nothing reaches his phone. Run with -Duser.timezone=UTC (the cases are made in UTC).
 */
public final class Parity {
    public static void main(String[] a) throws Exception {
        JSONArray cases = new JSONObject(new String(Files.readAllBytes(Paths.get(a[0])), "UTF-8")).getJSONArray("cases");
        int bad = 0;
        for (int i = 0; i < cases.length(); i++) {
            JSONObject c = cases.getJSONObject(i);
            JSONObject cfg = c.getJSONObject("cfg");
            if (cfg.isNull("punRun")) cfg.remove("punRun");
            JSONObject p = Pun.current(cfg, c.getLong("now"));
            String why = p == null ? null : p.optString("by", "Dad") + "'s punishment: " + p.optString("name", "");
            long left = p == null ? 0 : p.optLong("left", 0);
            String want = c.isNull("why") ? null : c.getString("why");
            boolean ok = (want == null ? why == null : want.equals(why)) && Math.abs(left - c.getLong("left")) < 1000;
            if (!ok) {
                bad++;
                System.out.println("DIFFERENT  " + c.getString("name") + ": pages say " + want + " / " + c.getLong("left") / 1000 + " s, Guard says " + why + " / " + left / 1000 + " s");
            }
        }
        System.out.println(bad == 0 ? "parity ok: " + cases.length() + " cases" : bad + " of " + cases.length() + " cases differ");
        System.exit(bad == 0 ? 0 : 1);
    }
}
