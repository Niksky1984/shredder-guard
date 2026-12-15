package com.wordshredder.guard;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.UserManager;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 📱 Phone control. Works only when Guard is the phone's Device Owner (set once with a USB cable, see README).
 * Dad's rules (control) decide when apps that "follow the rules" are paused, which apps are always allowed or blocked,
 * and which protections are on (no factory reset, no safe mode, …).
 */
final class Control {
    private Control() {}

    static boolean isOwner(Context c) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isDeviceOwnerApp(c.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private static ComponentName admin(Context c) {
        return new ComponentName(c, GuardAdmin.class);
    }

    /** Why the phone is locked right now, or null when it is free. Same rules as Dad's desk shows. */
    /** ❓ one line under the lock window's title: what opens the phone again (the same words as "My phone" in Word Shredder). */
    static String hint(String kind, String why) {
        if (why == null) why = "";
        if ("night".equals(kind) || "Sleep time".equals(why)) return "It opens by itself in the morning. Calls and the alarm still work.";
        if ("pun".equals(kind)) return "It ends by itself when the clock runs out.";
        if ("English first".equals(why)) return "Do your English session in Word Shredder: the phone opens as soon as it counts.";
        if ("No game time left".equals(why)) return "Every English session that counts earns more game time.";
        if (why.contains(" until ")) return "It opens by itself at that time. Only Mom or Dad can open it sooner.";
        if (why.contains("locked")) return "Only Mom or Dad can open it.";
        return "";
    }

    static String lockWhy(Checker.Status s) {
        if (s == null || s.cfg == null) return null;
        String pun = Pun.why(s.cfg);                                                         // ⛔ a punishment beats free time and every unlock
        if (pun != null) return pun;
        JSONObject ctl = s.cfg.optJSONObject("control");
        if (ctl == null) return null;
        if (System.currentTimeMillis() < ctl.optLong("freeUntil", 0)) return null;          // free time from Dad beats everything
        String mode = ctl.optString("mode", "off");
        if ("lock".equals(mode)) return ctl.optString("by", "Dad") + " locked the phone";
        long lu = ctl.optLong("lockUntil", 0);
        if (System.currentTimeMillis() < lu) {                                               // ⏱ locked for a while / until a time
            java.util.Calendar k = java.util.Calendar.getInstance();
            k.setTimeInMillis(lu);
            return ctl.optString("lockBy", "Dad") + String.format(java.util.Locale.US, " locked the phone until %02d:%02d", k.get(java.util.Calendar.HOUR_OF_DAY), k.get(java.util.Calendar.MINUTE));
        }
        JSONObject night = ctl.optJSONObject("night");
        if (night != null && night.optBoolean("on", false)) {
            if (asleepAt(night, Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1, s.minute)) return "Sleep time";   // weekly schedule, nights cross midnight
        }
        JSONObject earn = ctl.optJSONObject("earn");
        if (earn != null && earn.optBoolean("on", false) && s.gameMin >= 0) {
            int earned = (int) Math.min(earn.optInt("cap", 120), Math.round(earn.optDouble("base", 0) + s.englishMin * earn.optDouble("rate", 3)));
            if (earned - s.gameMin <= 0) return "No game time left";
        }
        if ("study".equals(mode) && !s.excused) {
            JSONArray slots = s.cfg.optJSONArray("slots");
            if (slots != null) {
                for (int i = 0; i < slots.length(); i++) {
                    JSONObject sl = slots.optJSONObject(i);
                    if (sl == null) continue;
                    if (s.minute >= Checker.hm(sl.optString("from", "00:00")) && !s.done.contains(i)) return "English first";
                }
            }
        }
        return null;
    }

    /* ---------- 🌙 sleep time ---------- */
    /** One day's row of the weekly sleep schedule (0 = Sunday): {on, from, to}. Without a weekly schedule every day uses from / to. */
    static int[] sleepRow(JSONObject night, int dow) {
        String df = night.optString("from", "23:10"), dt = night.optString("to", "06:10");
        JSONArray days = night.optJSONArray("days");
        JSONObject r = days == null ? null : days.optJSONObject(((dow % 7) + 7) % 7);
        if (r == null) return new int[]{1, Checker.hm(df), Checker.hm(dt)};
        return new int[]{r.optBoolean("on", true) ? 1 : 0, Checker.hm(r.optString("from", df)), Checker.hm(r.optString("to", dt))};
    }

    /** Is minute m of weekday dow (0 = Sunday) in sleep time? A night belongs to the evening's day: Friday's row = Friday 23:15 → Saturday 06:00. */
    static boolean asleepAt(JSONObject night, int dow, int m) {
        if (night == null || !night.optBoolean("on", false)) return false;
        int[] t = sleepRow(night, dow);
        if (t[0] == 1 && (t[1] <= t[2] ? m >= t[1] && m < t[2] : m >= t[1])) return true;
        int[] y = sleepRow(night, dow - 1);                                                     // last night's row, still running this morning
        return y[0] == 1 && y[1] > y[2] && m < y[2];
    }

    static boolean asleepNow(JSONObject night) {
        Calendar k = Calendar.getInstance();
        return asleepAt(night, k.get(Calendar.DAY_OF_WEEK) - 1, k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE));
    }

    /** 1 = sleep time now · 2 = sleep time, but Mom / Dad gave free time · 0 = day · -1 = no sleep time set. */
    static int sleepState(JSONObject cfg) {
        JSONObject ctl = cfg == null ? null : cfg.optJSONObject("control");
        JSONObject night = ctl == null ? null : ctl.optJSONObject("night");
        if (night == null || !night.optBoolean("on", false)) return -1;
        if (!asleepNow(night)) return 0;
        return System.currentTimeMillis() < ctl.optLong("freeUntil", 0) ? 2 : 1;
    }

    /** At night the whole phone sleeps (Dad's "whole phone" switch, on by default): only calls and the alarm clock still work. */
    static boolean nightAll(JSONObject cfg) {
        JSONObject ctl = cfg == null ? null : cfg.optJSONObject("control");
        JSONObject night = ctl == null ? null : ctl.optJSONObject("night");
        return night != null && night.optBoolean("all", true) && sleepState(cfg) == 1;
    }

    static boolean essential(String p) {
        String[] keep = {"dialer", "contacts", "telecom", "incallui", "com.android.phone", "deskclock", "clock", "emergency"};
        for (String k : keep) if (p.contains(k)) return true;
        return false;
    }

    /** Apps a person can open: [package, name]. */
    static List<String[]> launchable(Context c) {
        List<String[]> out = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> list = pm.queryIntentActivities(main, 0);
            List<String> seen = new ArrayList<>();
            for (ResolveInfo ri : list) {
                String p = ri.activityInfo.packageName;
                if (seen.contains(p)) continue;
                seen.add(p);
                out.add(new String[]{p, String.valueOf(ri.loadLabel(pm))});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String homePackage(Context c) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = c.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            return ri == null ? "" : ri.activityInfo.packageName;
        } catch (Exception e) {
            return "";
        }
    }

    /** Before Dad has decided: phone, messages, contacts, camera, clock, maps, WhatsApp, Chrome (Word Shredder) are always allowed. */
    static String defaultCat(String p) {
        String[] always = {"dialer", "contacts", "messaging", "mms", "camera", "deskclock", "clock", ".maps", "com.whatsapp", "com.android.chrome",
            "org.chromium.webapk", "calculator", "com.android.settings", "com.wordshredder"};
        for (String a : always) if (p.contains(a)) return "always";
        return "rules";
    }

    /** Apps in "follow the rules": their minutes count against the earned game time. */
    static Set<String> rulesApps(Context c, JSONObject cfg) {
        Set<String> out = new HashSet<>();
        JSONObject ctl = cfg == null ? null : cfg.optJSONObject("control");
        JSONObject apps = ctl == null ? null : ctl.optJSONObject("apps");
        String own = c.getPackageName(), home = homePackage(c);
        for (String[] app : launchable(c)) {
            String p = app[0];
            if (p.equals(own) || p.equals(home) || p.equals("com.android.settings")) continue;
            String cat = apps != null && apps.has(p) ? apps.optString(p, "rules") : defaultCat(p);
            if ("rules".equals(cat)) out.add(p);
        }
        return out;
    }

    /** The apps that must not open right now (blocked always, or following the rules while locked). */
    static Set<String> blockedSet(Context c, JSONObject cfg, boolean locked, List<String> freeOut) {
        Set<String> out = new HashSet<>();
        JSONObject ctl = cfg == null ? null : cfg.optJSONObject("control");
        JSONObject apps = ctl == null ? null : ctl.optJSONObject("apps");
        String own = c.getPackageName(), home = homePackage(c);
        boolean sleepAll = locked && nightAll(cfg);                                            // 🌙 the whole phone sleeps
        for (String[] app : launchable(c)) {
            String p = app[0];
            if (p.equals(own) || p.equals(home) || p.equals("com.android.settings")) continue;   // never pause Guard, the home screen or Settings
            String cat = apps != null && apps.has(p) ? apps.optString(p, "rules") : defaultCat(p);
            boolean block = "off".equals(cat) || ("rules".equals(cat) && locked) || (sleepAll && !essential(p));
            if (block) out.add(p);
            else if (freeOut != null) freeOut.add(p);
        }
        return out;
    }

    /** Pauses / unpauses apps and sets the protections. Returns the number of paused apps (-1 = not Device Owner). */
    static int apply(Context c, JSONObject cfg, boolean locked) {
        if (!isOwner(c)) return -1;
        DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        ComponentName a = admin(c);
        JSONObject ctl = cfg == null ? null : cfg.optJSONObject("control");
        List<String> free = new ArrayList<>();
        List<String> pause = new ArrayList<>(blockedSet(c, cfg, locked, free));
        try {
            if (!pause.isEmpty()) dpm.setPackagesSuspended(a, pause.toArray(new String[0]), true);
            if (!free.isEmpty()) dpm.setPackagesSuspended(a, free.toArray(new String[0]), false);
        } catch (Exception ignored) {
        }
        protect(c, dpm, a, ctl == null ? null : ctl.optJSONObject("protect"));
        Prefs.p(c).edit().putBoolean("released", false).apply();   // phone control is on (again)
        return pause.size();
    }

    private static void restrict(DevicePolicyManager dpm, ComponentName a, String key, boolean on) {
        try {
            if (on) dpm.addUserRestriction(a, key);
            else dpm.clearUserRestriction(a, key);
        } catch (Exception ignored) {
        }
    }

    private static void protect(Context c, DevicePolicyManager dpm, ComponentName a, JSONObject pr) {
        boolean reset = pr == null || pr.optBoolean("reset", true);
        boolean safe = pr == null || pr.optBoolean("safe", true);
        boolean unknown = pr == null || pr.optBoolean("unknown", true);
        if (System.currentTimeMillis() - Prefs.p(c).getLong("installOpen", 0) < 5 * 60_000L) unknown = false;   // 🔄 an update is installing
        boolean appsCtl = pr == null || pr.optBoolean("appsCtl", true);
        boolean time = pr == null || pr.optBoolean("time", true);
        boolean users = pr == null || pr.optBoolean("users", true);
        boolean debug = pr != null && pr.optBoolean("debug", false);
        boolean accounts = pr != null && pr.optBoolean("accounts", false);
        restrict(dpm, a, UserManager.DISALLOW_FACTORY_RESET, reset);
        restrict(dpm, a, UserManager.DISALLOW_SAFE_BOOT, safe);
        restrict(dpm, a, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, unknown);
        if (Build.VERSION.SDK_INT >= 29) restrict(dpm, a, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY, unknown);
        restrict(dpm, a, UserManager.DISALLOW_APPS_CONTROL, appsCtl);            // no force stop / clear data / disable for any app
        if (Build.VERSION.SDK_INT >= 28) restrict(dpm, a, UserManager.DISALLOW_CONFIG_DATE_TIME, time);
        if (time && Build.VERSION.SDK_INT >= 30) {
            try {
                dpm.setAutoTimeEnabled(a, true);
            } catch (Exception ignored) {
            }
        }
        restrict(dpm, a, UserManager.DISALLOW_ADD_USER, users);
        restrict(dpm, a, UserManager.DISALLOW_DEBUGGING_FEATURES, debug);
        restrict(dpm, a, UserManager.DISALLOW_MODIFY_ACCOUNTS, accounts);
        try {
            dpm.setUninstallBlocked(a, c.getPackageName(), true);                  // Guard can't be uninstalled
            for (String[] app : launchable(c)) if (app[0].startsWith("org.chromium.webapk")) dpm.setUninstallBlocked(a, app[0], true);   // nor Word Shredder
        } catch (Exception ignored) {
        }
    }

    /** Dad's PIN → "Release phone control": everything back to normal, Guard is a normal app again. */
    /** 🔄 For a moment while Guard updates itself: lift "no apps from outside Google Play" (the next check puts it back). */
    static void allowInstall(Context c, boolean allow) {
        if (!isOwner(c)) return;
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName a = admin(c);
            if (allow) {
                dpm.clearUserRestriction(a, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES);
                if (Build.VERSION.SDK_INT >= 29) dpm.clearUserRestriction(a, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY);
                Prefs.p(c).edit().putLong("installOpen", System.currentTimeMillis()).apply();
            } else Prefs.p(c).edit().putLong("installOpen", 0).apply();
        } catch (Exception ignored) {
        }
    }

    /* ---------- 🙈 the home-screen icon ---------- */
    static boolean hideWanted(JSONObject cfg) {
        JSONObject ctl = cfg == null ? null : cfg.optJSONObject("control");
        JSONObject pr = ctl == null ? null : ctl.optJSONObject("protect");
        return pr != null && pr.optBoolean("hide", false);
    }

    /** Shows or hides Guard's icon. Not set up yet = always shown. */
    static void showIcon(Context c, boolean show) {
        try {
            PackageManager pm = c.getPackageManager();
            ComponentName cn = new ComponentName(c.getPackageName(), c.getPackageName() + ".Open");
            int want = show ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            if (pm.getComponentEnabledSetting(cn) != want) pm.setComponentEnabledSetting(cn, want, PackageManager.DONT_KILL_APP);
        } catch (Exception ignored) {
        }
    }

    /** From the last rules Guard saw (after a restart or an update). */
    static void syncIcon(Context c) {
        JSONObject cfg = null;
        try {
            String x = Prefs.p(c).getString("cfg", "");
            if (!x.isEmpty()) cfg = new JSONObject(x);
        } catch (Exception ignored) {
        }
        showIcon(c, !Prefs.configured(c) || Prefs.p(c).getBoolean("released", false) || !hideWanted(cfg));
    }

    static void release(Context c) {
        Prefs.p(c).edit().putBoolean("released", true).apply();
        showIcon(c, true);
        if (!isOwner(c)) return;
        DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        ComponentName a = admin(c);
        List<String> all = new ArrayList<>();
        for (String[] app : launchable(c)) all.add(app[0]);
        try {
            dpm.setPackagesSuspended(a, all.toArray(new String[0]), false);
        } catch (Exception ignored) {
        }
        String[] keys = {UserManager.DISALLOW_FACTORY_RESET, UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_APPS_CONTROL, UserManager.DISALLOW_ADD_USER, UserManager.DISALLOW_DEBUGGING_FEATURES, UserManager.DISALLOW_MODIFY_ACCOUNTS};
        for (String k : keys) restrict(dpm, a, k, false);
        if (Build.VERSION.SDK_INT >= 29) restrict(dpm, a, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY, false);
        if (Build.VERSION.SDK_INT >= 28) restrict(dpm, a, UserManager.DISALLOW_CONFIG_DATE_TIME, false);
        try {
            dpm.setUninstallBlocked(a, c.getPackageName(), false);
            for (String[] app : launchable(c)) if (app[0].startsWith("org.chromium.webapk")) dpm.setUninstallBlocked(a, app[0], false);
            dpm.clearDeviceOwnerApp(c.getPackageName());
        } catch (Exception ignored) {
        }
    }

    /** The list of his apps for Dad's desk (log/guard-apps.json), sent when it changes or every 6 hours. */
    static void reportApps(Context c) {
        try {
            List<String[]> list = launchable(c);
            JSONArray arr = new JSONArray();
            StringBuilder sig = new StringBuilder();
            for (String[] app : list) {
                if (app[0].equals(c.getPackageName())) continue;
                JSONObject o = new JSONObject();
                o.put("p", app[0]);
                o.put("l", app[1]);
                arr.put(o);
                sig.append(app[0]).append(';');
            }
            SharedPreferences p = Prefs.p(c);
            long now = System.currentTimeMillis();
            if (sig.toString().equals(p.getString("appsSig", "")) && now - p.getLong("appsAt", 0) < 6 * 3600_000L) return;
            String tok = Prefs.get(c, "token"), url = Checker.base(c) + "log/guard-apps.json";
            String cur = Net.get(url, tok, "application/vnd.github+json");
            String sha = cur == null ? null : new JSONObject(cur).optString("sha", null);
            JSONObject body = new JSONObject();
            body.put("at", now);
            body.put("apps", arr);
            JSONObject req = new JSONObject();
            req.put("message", "guard apps");
            req.put("content", Base64.encodeToString(body.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            if (sha != null && !sha.isEmpty()) req.put("sha", sha);
            int code = Net.put(url, tok, req.toString());
            if (code < 300) p.edit().putString("appsSig", sig.toString()).putLong("appsAt", now).apply();
        } catch (Exception ignored) {
        }
    }
}
