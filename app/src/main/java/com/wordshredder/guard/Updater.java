package com.wordshredder.guard;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Build;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;

/**
 * 🔄 Guard updates itself. The GitHub build puts the new APK into Dad's private repo (guard/ShredderGuard.apk + guard/version.json);
 * once an hour Guard looks, and when there is a newer version it installs it silently (only a Device Owner may do that).
 */
final class Updater {
    private Updater() {}

    private static final String RAW = "application/vnd.github.raw+json";

    static int installedCode(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 28) return (int) c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    /** Run off the main thread. */
    static void check(Context c) {
        if (!Control.isOwner(c)) return;
        SharedPreferences p = Prefs.p(c);
        long now = System.currentTimeMillis();
        if (now - p.getLong("updCheck", 0) < 60 * 60_000L) return;
        p.edit().putLong("updCheck", now).apply();
        try {
            String tok = Prefs.get(c, "token"), base = Checker.base(c);
            String v = Net.get(base + "guard/version.json", tok, RAW);
            if (v == null) return;
            JSONObject j = new JSONObject(v);
            int code = j.optInt("code", 0);
            if (code <= installedCode(c)) return;
            if (code == p.getInt("updFailed", -1) && now - p.getLong("updFailAt", 0) < 6 * 3_600_000L) return;   // failed: try again in 6 h
            File f = new File(c.getCacheDir(), "update.apk");
            Net.download(base + "guard/ShredderGuard.apk", f, tok, RAW);
            String want = j.optString("sha256", "");
            if (!want.isEmpty() && !want.equalsIgnoreCase(sha256(f))) {
                fail(c, code, "download damaged");
                return;
            }
            Control.allowInstall(c, true);                                       // "no apps from outside Google Play" would block it
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            sp.setAppPackageName(c.getPackageName());
            if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int id = pi.createSession(sp);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (OutputStream o = s.openWrite("guard.apk", 0, f.length()); InputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                    s.fsync(o);
                }
                Intent i = new Intent(c, Result.class).putExtra("code", code);
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                s.commit(PendingIntent.getBroadcast(c, 77, i, fl).getIntentSender());
            }
            p.edit().putString("updNote", "Installing " + j.optString("name", "" + code)).apply();
        } catch (Exception e) {
            p.edit().putString("updNote", "Update check failed: " + e.getMessage()).apply();
        }
    }

    private static void fail(Context c, int code, String why) {
        Prefs.p(c).edit().putInt("updFailed", code).putLong("updFailAt", System.currentTimeMillis()).putString("updNote", "Update failed: " + why).apply();
        Control.allowInstall(c, false);
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** The installer's answer. On success Android restarts Guard (MY_PACKAGE_REPLACED). */
    public static class Result extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, 1);
            if (st != PackageInstaller.STATUS_SUCCESS) fail(c, i.getIntExtra("code", 0), "status " + st + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }
    }
}
