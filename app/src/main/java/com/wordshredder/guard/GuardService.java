package com.wordshredder.guard;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs all the time (foreground service), checks every minute and shows Dad's alert video over any app. */
public class GuardService extends Service {
    private static final String CH = "guard_quiet";   // minimum importance: no icon in the status bar, folded at the bottom of the shade
    private static final int NID = 7;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private WindowManager wm;
    private View overlay;
    private boolean overlayTest;
    private volatile boolean busy;
    private final ExecutorService watchExec = Executors.newSingleThreadExecutor();
    private volatile Set<String> blocked = Collections.emptySet();   // apps that must not open right now
    private volatile long lastHandled;                                // newest "app came to front" event already handled
    private long clipUntil;
    private volatile JSONObject cfgNow;                               // the newest rules (for the sleep check)
    private int sleepTick;
    private boolean prevOverlay = true, prevUsage = true, cheatToShow;

    // 🧊 every 0.8 s: did he just try to open a paused/blocked app? (needs Usage access)
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (!blocked.isEmpty()) watchExec.execute(GuardService.this::watchOnce);
            if (++sleepTick % 5 == 0) sleepCheck();                         // 🌙 every 4 s
            h.postDelayed(this, 800);
        }
    };

    // 🚫 the clock set by hand = a trick (automatic time changes are fine)
    private final BroadcastReceiver timeRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            int auto = 1;
            try {
                auto = Settings.Global.getInt(getContentResolver(), Settings.Global.AUTO_TIME, 1);
            } catch (Exception ignored) {
            }
            if (auto == 0) cheat("Changed the clock by hand", true);
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            loop();
            h.postDelayed(this, 60_000);
        }
    };

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, GuardService.class));
        } catch (Exception ignored) {
        }
    }

    static void scheduleWatchdog(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            Intent i = new Intent(c, BootReceiver.class).setAction("com.wordshredder.guard.WATCH");
            PendingIntent pi = PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            long q = 15 * 60_000L;
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + q, q, pi);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        SharedPreferences sp = Prefs.p(this);                      // last known permission state (a switch-off while Guard was stopped still counts)
        prevOverlay = sp.getBoolean("pOverlay", Settings.canDrawOverlays(this));
        prevUsage = sp.getBoolean("pUsage", Usage.hasAccess(this));
        startFg();
        scheduleWatchdog(this);
        h.post(tick);
        h.post(watch);
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(timeRx, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(timeRx, f);
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if ("test".equals(act)) h.post(() -> showOverlay(Prefs.p(this).getInt("every", 7), true));
        if ("testyeti".equals(act)) h.post(() -> showClip("yeti"));
        if ("testcheat".equals(act)) h.post(() -> showClip("cheat"));
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        h.removeCallbacks(watch);
        try {
            unregisterReceiver(timeRx);
        } catch (Exception ignored) {
        }
        removeOverlay();
        bg.shutdownNow();
        watchExec.shutdownNow();
        super.onDestroy();
    }

    /* ---------- notification (Android needs one for a service that always runs) ---------- */
    private Notification note(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH)
            .setContentTitle("Shredder Guard")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_guard)
            .setOngoing(true)
            .setContentIntent(pi)
            .build();
    }

    private void startFg() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        try {
            nm.deleteNotificationChannel("guard");                    // the old, more visible channel
        } catch (Exception ignored) {
        }
        nm.createNotificationChannel(new NotificationChannel(CH, "Status", NotificationManager.IMPORTANCE_MIN));
        Notification n = note("English time is checked every minute");
        if (Build.VERSION.SDK_INT >= 34) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NID, n);
    }

    private void setNote(String text) {
        Prefs.p(this).edit().putString("statusText", text).putLong("statusAt", System.currentTimeMillis()).apply();
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NID, note(text));
        } catch (Exception ignored) {
        }
    }

    /* ---------- the loop ---------- */
    private void loop() {
        if (busy || !Prefs.configured(this)) return;
        busy = true;
        final boolean canDraw = Settings.canDrawOverlays(this);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        final boolean battery = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        bg.execute(() -> {
            try {
                SharedPreferences p = Prefs.p(this);
                long now = System.currentTimeMillis();
                boolean owner = Control.isOwner(this);
                // every minute near his session windows; with phone control every 2 minutes at least (Dad's changes arrive fast); else every 10 min
                long every = p.getBoolean("hot", true) ? 60_000L : owner ? 2 * 60_000L : 10 * 60_000L;
                String why = p.getString("lockWhy", "");
                boolean changed = false;
                if (now - p.getLong("lastCheck", 0) >= every - 5_000) {
                    Checker.Status s = Checker.check(this);
                    p.edit().putLong("lastCheck", now).putBoolean("hot", s.hot).putInt("every", s.every).apply();
                    String w = Control.lockWhy(s);
                    p.edit().putInt("gameMin", s.gameMin).putInt("englishMin", s.englishMin).apply();
                    Notify.missed(this, s);
                    if (owner && s.cfg != null) Control.apply(this, s.cfg, w != null);
                    if (s.cfg != null) blocked = Control.blockedSet(this, s.cfg, w != null, null);
                    Control.syncIcon(this);
                    if (s.cfg != null) cfgNow = s.cfg;                                       // 🙈 hide / show the icon as Dad set it   // also without Device Owner: then Guard sends him back home
                    String nw = w == null ? "" : w;
                    changed = !nw.equals(why);
                    why = nw;
                    p.edit().putString("lockWhy", why).apply();
                    h.post(() -> decide(s, canDraw));
                    final JSONObject m = canDraw ? Msg.next(this, s.cfg) : null;      // 💬 a new message from Mom / Dad
                    if (m != null) {
                        final File mf = Msg.media(this, m);
                        h.post(() -> showMsg(m, mf));
                    }
                }
                if (changed || now - p.getLong("lastBeat", 0) >= 15 * 60_000L) {
                    Checker.heartbeat(this, canDraw, battery, owner, why.isEmpty() ? null : why);
                    p.edit().putLong("lastBeat", now).apply();
                }
                Control.reportApps(this);
                Updater.check(this);                                              // 🔄 once an hour: a newer Guard from Dad's repo?
                if (now - p.getLong("lastUsage", 0) >= 10 * 60_000L) {        // 📊 every 10 min
                    Usage.report(this);
                    p.edit().putLong("lastUsage", now).apply();
                }
                if (now - p.getLong("lastVideo", 0) >= 30 * 60_000L) {
                    Checker.syncVideo(this);
                    p.edit().putLong("lastVideo", now).apply();
                }
            } finally {
                busy = false;
            }
        });
    }

    /* ---------- 🧊 blocked app · 🚫 cheating ---------- */
    private void watchOnce() {
        if (!Usage.hasAccess(this)) return;
        Object[] ev = Usage.lastResumed(this, 4000);
        if (ev == null) return;
        long ts = (Long) ev[2];
        if (ts <= lastHandled) return;
        String pkg = (String) ev[0], cls = (String) ev[1];
        boolean pausedDialog = cls.contains("SuspendedAppActivity");          // Android's "App paused" window (Device Owner)
        if (!pausedDialog && !blocked.contains(pkg)) return;
        lastHandled = ts;
        h.post(() -> {
            goHome();
            if (overlay == null && System.currentTimeMillis() > clipUntil) showClip("yeti");
        });
    }

    private void goHome() {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    /** A trick: remember it for Dad's desk, and play No_cheating_notice (now, or when Guard can show it again). */
    private void cheat(String what, boolean showNow) {
        SharedPreferences p = Prefs.p(this);
        try {
            JSONArray a = new JSONArray(p.getString("cheats", "[]"));
            JSONObject o = new JSONObject();
            o.put("at", System.currentTimeMillis());
            o.put("what", what);
            JSONArray b = new JSONArray();
            for (int i = Math.max(0, a.length() - 19); i < a.length(); i++) b.put(a.get(i));
            b.put(o);
            p.edit().putString("cheats", b.toString()).putLong("lastBeat", 0).apply();   // report at the next check
        } catch (Exception ignored) {
        }
        try {
            bg.execute(() -> Notify.post(this, "cheat", "🚫 Shredder Guard caught a trick", what, "no_entry", 4));
        } catch (Exception ignored) {
        }
        if (showNow && Settings.canDrawOverlays(this)) h.post(() -> showClip("cheat"));
        else cheatToShow = true;
    }

    /** 🧊 / 🚫: Dad's 9:16 video with sound, full screen, closes by itself when it ends. */
    void showClip(String key) {
        if (!Settings.canDrawOverlays(this)) return;
        if (overlay != null) removeOverlay();
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener((v, code, e) -> code == KeyEvent.KEYCODE_BACK);
        File f = new File(getFilesDir(), key + ".mp4");
        long max;
        if (f.exists() && f.length() > 0) {
            VideoView vv = new VideoView(this);
            root.addView(vv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            vv.setOnCompletionListener(mp -> removeOverlay());
            vv.setOnErrorListener((mp, what, extra) -> {
                removeOverlay();
                return true;
            });
            vv.setVideoPath(f.getAbsolutePath());
            vv.start();
            max = 25_000;
        } else {
            TextView t = new TextView(this);
            t.setText("cheat".equals(key) ? "🚫\n\nNo cheating!\n\nDad sees this." : "goodnight".equals(key) ? "🌙\n\nGood night!\n\nThe phone sleeps now." : "goodmorning".equals(key) ? "☀️\n\nGood morning!" : "🧊\n\nLocked.\n\nEnglish first.");
            t.setTextColor(Color.WHITE);
            t.setTextSize(30);
            t.setGravity(Gravity.CENTER);
            root.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            max = 3_500;
        }
        addBorder(root, key);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE);
        try {
            wm.addView(root, lp);
            overlay = root;
            overlayTest = true;                      // the check loop must not take it away early
            root.requestFocus();
            final View me = root;
            h.postDelayed(() -> {
                if (overlay == me) removeOverlay();
            }, max);
            clipUntil = System.currentTimeMillis() + max + 4_000;
        } catch (Exception e) {
            overlay = null;
        }
    }

    /** 🖼️ Dad's screen border (Studio → Media): a picture with a see-through middle over the 9:16 clip. key = which clip. */
    private void addBorder(FrameLayout root, String key) {
        try {
            File f = new File(getFilesDir(), "border.img");
            if (!f.exists() || f.length() == 0) return;
            String bf = Prefs.p(this).getString("borderFor", "");
            if (!bf.isEmpty() && !new JSONObject(bf).optBoolean(key, true)) return;
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_XY);
            if (Build.VERSION.SDK_INT >= 28) {
                Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(f));
                iv.setImageDrawable(d);
                if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).start();      // animated WebP / GIF twinkles
            } else iv.setImageBitmap(BitmapFactory.decodeFile(f.getAbsolutePath()));
            root.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        } catch (Exception ignored) {
        }
    }

    /** 💬 Mom's / Dad's message: their GIF / MP4 full screen, the title and text at the bottom, OK after 3 s. */
    void showMsg(JSONObject m, File media) {
        if (!Settings.canDrawOverlays(this) || overlay != null) return;      // something else is on screen: next check
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener((v, code, e) -> code == KeyEvent.KEYCODE_BACK);
        String kind = m.optString("kind", "msg");
        if (media != null) {
            if (Msg.isVideo(m.optString("url", ""))) {
                VideoView vv = new VideoView(this);
                root.addView(vv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
                vv.setOnCompletionListener(mp -> vv.start());                 // loops until OK
                vv.setOnErrorListener((mp, what, extra) -> true);
                vv.setVideoPath(media.getAbsolutePath());
                vv.start();
            } else {
                WebView wv = new WebView(this);
                try {
                    wv.getSettings().setAllowFileAccess(true);
                } catch (Exception ignored) {
                }
                wv.setVerticalScrollBarEnabled(false);
                wv.setHorizontalScrollBarEnabled(false);
                wv.setBackgroundColor(Color.BLACK);
                wv.loadDataWithBaseURL("file://" + media.getParent() + "/", "<html><body style=\"margin:0;background:#000;height:100vh;display:flex;align-items:center;justify-content:center\"><img src=\"" + media.getName() + "\" style=\"max-width:100%;max-height:100%\"></body></html>", "text/html", "utf-8", null);
                root.addView(wv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            }
        } else {
            TextView ic = new TextView(this);
            ic.setText("gift".equals(kind) ? "🎁" : "no".equals(kind) ? "❌" : "lock".equals(kind) ? "🔒" : "unlock".equals(kind) ? "🔓" : "💬");
            ic.setTextSize(90);
            ic.setGravity(Gravity.CENTER);
            root.addView(ic, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }
        addBorder(root, "msg");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(36));
        box.setBackgroundColor(0xB0000000);
        TextView t = new TextView(this);
        t.setText(m.optString("title", "💬 Message"));
        t.setTextColor(Color.WHITE);
        t.setTextSize(24);
        t.setGravity(Gravity.CENTER);
        box.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        String text = m.optString("text", "");
        if (!text.isEmpty()) {
            TextView x = new TextView(this);
            x.setText(text);
            x.setTextColor(0xFFE8EEF4);
            x.setTextSize(19);
            x.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            xl.topMargin = dp(8);
            box.addView(x, xl);
        }
        Button ok = button("OK", 0xFFE9A85A, 0xFF3A2208);
        ok.setVisibility(View.GONE);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = dp(14);
        box.addView(ok, bl);
        root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        ok.setOnClickListener(v -> removeOverlay());
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE);
        try {
            wm.addView(root, lp);
            overlay = root;
            overlayTest = true;                      // stays until he taps OK
            root.requestFocus();
            Msg.seen(this, m);
            h.postDelayed(() -> ok.setVisibility(View.VISIBLE), 3_000);
        } catch (Exception e) {
            overlay = null;
        }
    }

    /** 🌙 Sleep time starts → goodnight.mp4 once, then the phone sleeps. ☀️ It ends → Goodmorning.mp4 once, the first time he switches the screen on. */
    private void sleepCheck() {
        JSONObject cfg = cfgNow;
        if (cfg == null) {
            try {
                String x = Prefs.p(this).getString("cfg", "");
                if (!x.isEmpty()) cfg = cfgNow = new JSONObject(x);
            } catch (Exception ignored) {
            }
            if (cfg == null) return;
        }
        SharedPreferences p = Prefs.p(this);
        int st = Control.sleepState(cfg), was = p.getInt("sleepWas", -2);
        long now = System.currentTimeMillis();
        if (st != was) {
            SharedPreferences.Editor e = p.edit().putInt("sleepWas", st);
            if (st == 1 && (was == 0 || was == 2)) e.putLong("gnDue", now).putLong("gmDue", 0);           // sleep starts (or the free time ran out)
            else if (st == 0 && (was == 1 || was == 2)) e.putLong("gmDue", now).putLong("gnDue", 0);      // morning
            else if (st == 2) e.putLong("gnDue", 0);                                                       // free time: no good night yet
            e.putLong("lastCheck", 0).apply();
            if (was != -2) loop();                                          // lock / unlock the apps now, not at the next check
        }
        if (overlay != null || !Settings.canDrawOverlays(this)) return;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return;                       // screen off: plays when he switches it on
        long gn = p.getLong("gnDue", 0), gm = p.getLong("gmDue", 0);
        if (gn > 0) {
            p.edit().putLong("gnDue", 0).apply();
            if (st == 1) showClip("goodnight");
        } else if (gm > 0) {
            p.edit().putLong("gmDue", 0).apply();
            if (st == 0 && now - gm < 8 * 3_600_000L) showClip("goodmorning");
        }
    }

    private void decide(Checker.Status s, boolean canDraw) {
        boolean usage = Usage.hasAccess(this);
        if (prevOverlay && !canDraw) cheat("Switched off \"Display over other apps\"", false);
        if (prevUsage && !usage) cheat("Switched off \"Usage access\"", false);
        if (canDraw && cheatToShow && overlay == null) {
            cheatToShow = false;
            showClip("cheat");
        }
        prevOverlay = canDraw;
        prevUsage = usage;
        Prefs.p(this).edit().putBoolean("pOverlay", canDraw).putBoolean("pUsage", usage).apply();
        String text;
        if (!s.alertOn) text = "Alerts are off (Dad's desk → Rules)";
        else if (s.running) text = "Session running: no alerts";
        else if (s.due) text = "English time! Alert every " + s.every + " min until the session is done";
        else text = "Today: " + s.slotsDone + " of " + s.slotsTotal + " sessions done";
        String lw = Prefs.p(this).getString("lockWhy", "");
        if (!lw.isEmpty()) text = "🔒 " + lw + " · " + text;
        if (!s.note.isEmpty()) text = text + " · " + s.note;
        setNote(text);
        if (!s.due) {
            if (!overlayTest) removeOverlay();     // the session started or is done: take the alert away
            return;
        }
        if (overlay != null || !canDraw) return;
        long last = Prefs.p(this).getLong("lastAlert", 0);
        if (System.currentTimeMillis() - last >= s.every * 60_000L - 5_000) showOverlay(s.every, false);
    }

    /* ---------- the alert over other apps ---------- */
    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private Button button(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setTextColor(fg);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(16));
        b.setBackground(d);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        return b;
    }

    void showOverlay(int every, boolean test) {
        if (overlay != null || !Settings.canDrawOverlays(this)) return;
        SharedPreferences p = Prefs.p(this);
        String today = Checker.today();
        if (!test) {
            int n = today.equals(p.getString("alertDay", "")) ? p.getInt("alerts", 0) : 0;
            p.edit().putLong("lastAlert", System.currentTimeMillis()).putString("alertDay", today).putInt("alerts", n + 1).apply();
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener((v, code, e) -> code == KeyEvent.KEYCODE_BACK);   // Back does nothing

        final LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.VERTICAL);
        acts.setVisibility(View.GONE);
        acts.setPadding(dp(20), dp(10), dp(20), dp(40));
        Button go = button("▶  Start my English now", 0xFFE9A85A, 0xFF3A2208);
        Button later = button(test ? "Close the test" : "OK, again in " + every + " min", 0x40FFFFFF, Color.WHITE);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = dp(10);
        acts.addView(go, bl);
        acts.addView(later, new LinearLayout.LayoutParams(bl));

        File f = new File(getFilesDir(), "alert.mp4");
        if (f.exists() && f.length() > 0) {
            VideoView vv = new VideoView(this);
            root.addView(vv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            vv.setOnCompletionListener(mp -> acts.setVisibility(View.VISIBLE));          // the buttons come only after the video
            vv.setOnErrorListener((mp, what, extra) -> {
                acts.setVisibility(View.VISIBLE);
                return true;
            });
            vv.setVideoPath(f.getAbsolutePath());
            vv.start();
            h.postDelayed(() -> acts.setVisibility(View.VISIBLE), 30_000);
        } else {
            TextView t = new TextView(this);
            t.setText("🚨\n\nEnglish time!\n\nYour session is waiting.\nThis is not a request.");
            t.setTextColor(Color.WHITE);
            t.setTextSize(28);
            t.setGravity(Gravity.CENTER);
            root.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            h.postDelayed(() -> acts.setVisibility(View.VISIBLE), 5_000);
        }
        addBorder(root, "alert");
        root.addView(acts, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        go.setOnClickListener(v -> {
            removeOverlay();
            openWordShredder();
        });
        later.setOnClickListener(v -> removeOverlay());

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE);
        try {
            wm.addView(root, lp);
            overlay = root;
            overlayTest = test;
            root.requestFocus();
        } catch (Exception e) {
            overlay = null;
        }
    }

    private void removeOverlay() {
        if (overlay == null) return;
        try {
            wm.removeView(overlay);
        } catch (Exception ignored) {
        }
        overlay = null;
        overlayTest = false;
    }

    private void openWordShredder() {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(Prefs.get(this, "site") + "#go"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {
        }
    }
}
