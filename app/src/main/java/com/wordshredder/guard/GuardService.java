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
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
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
    private String overlayKind = "";                                   // which pop-up is on screen (alert, msg, night, lock, pun, yeti, …)
    // 🪟 the night / lock / punishment window (Pop: how long it stays, how it closes, when it comes back)
    private String stickyKey, stickyKind, stickyWhy = "";
    private boolean stickyDue;
    private long stickyShownAt, stickyNextAt, stickyHideUntil;
    private JSONObject punCfg;
    private String punWhy;
    private long punAt;
    private long clockLeft = -1;                     // ⏱ the next punishment window gets the live clock after its video (ms left of the run)
    private String clockOwner = "Dad";
    private long punSeenAt;                          // when a running punishment was last seen (its end window only right after it)
    private Runnable punClockEnd;                    // the clock on screen: crack the ice and play "punishment: unlocked"

    // 🧊 every 0.8 s: did he just try to open a paused/blocked app? (needs Usage access)
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (!blocked.isEmpty()) watchExec.execute(GuardService.this::watchOnce);
            if (++sleepTick % 5 == 0) {                                     // 🌙 every 4 s
                sleepCheck();
                stickyCheck();
            }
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

    // 💡 the screen came on: a night / lock / punishment window set to "each time the screen turns on" comes back
    private final BroadcastReceiver screenRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (stickyKind == null || (overlay != null && stickyKind.equals(overlayKind))) return;
            if ("screen".equals(Pop.of(cfgNow, stickyKind).again)) stickyDue = true;
            h.postDelayed(GuardService.this::stickyCheck, 600);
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
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenRx, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(screenRx, f);
        } catch (Exception ignored) {
        }
        stickyKey = Prefs.p(this).getString("stickyKey", null);           // the same night / lock after a restart is not a new one
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if ("test".equals(act)) h.post(() -> showOverlay(Prefs.p(this).getInt("every", 7), true));
        if ("testyeti".equals(act)) h.post(() -> showClip("yeti", true));
        if ("testcheat".equals(act)) h.post(() -> showClip("cheat", true));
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
        try {
            unregisterReceiver(screenRx);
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
                    p.edit().putInt("gameMin", s.gameMin).putInt("englishMin", s.englishMin).putBoolean("sessRun", s.running).apply();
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
                    JSONObject m0 = canDraw ? Msg.next(this, s.cfg) : null;           // 💬 a new message from Mom / Dad (it beats the night / lock window)
                    if (m0 == null && canDraw) m0 = Msg.warn(this, s);                // ⏰ last chance before a session closes (made here, on time)
                    final JSONObject m = m0;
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
                    p.edit().putLong("lastUsage", now).apply();
                    Usage.report(this);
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

    /* ---------- 🪟 one full-screen window, shaped by Mom's / Dad's pop-up settings (Pop) ---------- */
    private static boolean isVideo(File f) {
        String n = f.getName().toLowerCase();
        return n.endsWith(".mp4") || n.endsWith(".webm") || n.endsWith(".mov");
    }

    private static FrameLayout.LayoutParams full() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
    }

    interface Closed {
        void done(String how);      // auto (time / video over) · ok · pin · other (a button of the window)
    }

    /**
     * Dad's video / picture full screen over any app.
     * now   = small buttons he can use at once (📞 Phone, ▶ English) · later = buttons that come with the close button
     * okLabel = text of the OK button · fallback = big text when there is no media.
     */
    private boolean showWin(String kind, String borderKey, File media, String fallback, int fallbackSize, String title, String text, Pop c, boolean test,
                            Button[] now, Button[] later, String okLabel, Closed onClosed) {
        if (!Settings.canDrawOverlays(this)) return false;
        if (overlay != null) {
            if (Pop.isState(overlayKind) && !Pop.isState(kind)) stickyDue = true;      // the night / lock window comes back after this one
            removeOverlay();
        }
        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener((v, code, e) -> code == KeyEvent.KEYCODE_BACK);            // Back does nothing
        final boolean clip = "clip".equals(c.stay);
        final boolean[] gone = {false};
        final Closed[] fin = new Closed[1];
        fin[0] = how -> {
            if (gone[0]) return;
            gone[0] = true;
            if (overlay == root) removeOverlay();
            if (onClosed != null) onClosed.done(how);
        };
        final LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.VERTICAL);
        acts.setVisibility(View.GONE);
        final Runnable showActs = () -> acts.setVisibility(View.VISIBLE);
        final boolean withClock = "pun".equals(kind) && clockLeft > 0;             // ⏱ the punishment window: the video once, then the live clock
        final long cLeft = clockLeft;
        final String cOwner = clockOwner;
        clockLeft = -1;
        final boolean[] clockOn = {false};
        final View[] vRef = new View[1];
        final Runnable toClock = () -> {
            if (gone[0] || clockOn[0]) return;
            clockOn[0] = true;
            if (vRef[0] != null) {
                try {
                    if (vRef[0] instanceof VideoView) ((VideoView) vRef[0]).stopPlayback();
                } catch (Exception ignored) {
                }
                root.removeView(vRef[0]);
            }
            final PunClock[] pc = new PunClock[1];
            pc[0] = new PunClock(this, cLeft, () -> punFree(root, pc[0], fin[0], cOwner));
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP);
            cl.topMargin = dp(28);
            cl.bottomMargin = dp(test ? 120 : 190);
            cl.leftMargin = cl.rightMargin = dp(10);
            root.addView(pc[0], 0, cl);
            punClockEnd = () -> punFree(root, pc[0], fin[0], cOwner);
            if (clip) h.postDelayed(() -> {
                if (!pc[0].cracking()) fin[0].done("auto");
            }, 30_000);
        };
        boolean video = false, picture = false;
        if (media != null && media.exists() && media.length() > 0) {
            if (isVideo(media)) {
                video = true;
                VideoView vv = new VideoView(this);
                vRef[0] = vv;
                root.addView(vv, full());
                vv.setOnPreparedListener(mp -> {
                    try {
                        mp.setLooping(c.loop && !clip && !withClock);
                        if (!c.sound) mp.setVolume(0f, 0f);
                    } catch (Exception ignored) {
                    }
                });
                vv.setOnCompletionListener(mp -> {                           // not called while it loops
                    if (withClock) toClock.run();
                    else if (clip) fin[0].done("auto");
                    else if (c.okSec < 0) showActs.run();                        // the buttons come only after the video
                });
                vv.setOnErrorListener((mp, what, extra) -> {
                    if (withClock) toClock.run();
                    else if (clip) h.postDelayed(() -> fin[0].done("auto"), 3_500);
                    else showActs.run();
                    return true;
                });
                vv.setVideoPath(media.getAbsolutePath());
                vv.start();
            } else {
                picture = true;
                WebView wv = new WebView(this);
                try {
                    wv.getSettings().setAllowFileAccess(true);
                } catch (Exception ignored) {
                }
                wv.setVerticalScrollBarEnabled(false);
                wv.setHorizontalScrollBarEnabled(false);
                wv.setBackgroundColor(Color.BLACK);
                vRef[0] = wv;
                wv.loadDataWithBaseURL("file://" + media.getParent() + "/", "<html><body style=\"margin:0;background:#000;height:100vh;display:flex;align-items:center;justify-content:center\"><img src=\"" + media.getName() + "\" style=\"max-width:100%;max-height:100%\"></body></html>", "text/html", "utf-8", null);
                root.addView(wv, full());
            }
        }
        if (!video && !picture && !withClock) {
            TextView t = new TextView(this);
            t.setText(fallback);
            t.setTextColor(Color.WHITE);
            t.setTextSize(fallbackSize);
            t.setGravity(Gravity.CENTER);
            root.addView(t, full());
        }
        addBorder(root, borderKey);

        // the bottom: title, text, small buttons, then the buttons that come later (with OK / PIN)
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(36));
        boolean boxUsed = false;
        if (title != null && !title.isEmpty()) {
            TextView t = new TextView(this);
            t.setText(title);
            t.setTextColor(Color.WHITE);
            t.setTextSize(24);
            t.setGravity(Gravity.CENTER);
            box.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            boxUsed = true;
        }
        if (text != null && !text.isEmpty()) {
            TextView x = new TextView(this);
            x.setText(text);
            x.setTextColor(0xFFE8EEF4);
            x.setTextSize(19);
            x.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            xl.topMargin = dp(8);
            box.addView(x, xl);
            boxUsed = true;
        }
        if (now != null && now.length > 0) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (Button b : now) {
                if (b == null) continue;
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                bl.setMargins(dp(4), dp(10), dp(4), 0);
                row.addView(b, bl);
            }
            box.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            boxUsed = true;
        }
        if (later != null) for (Button b : later) {
            if (b == null) continue;
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.topMargin = dp(10);
            acts.addView(b, bl);
        }
        String close = test && "none".equals(c.close) ? "ok" : c.close;                 // a test can always be closed
        if ("ok".equals(close)) {
            Button ok = button(okLabel, later != null && later.length > 0 ? 0x40FFFFFF : 0xFFE9A85A, later != null && later.length > 0 ? Color.WHITE : 0xFF3A2208);
            ok.setOnClickListener(v -> fin[0].done("ok"));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.topMargin = dp(10);
            acts.addView(ok, bl);
        } else if ("pin".equals(close)) {
            Button pin = button("🔒 Mom / Dad: PIN", 0x40FFFFFF, Color.WHITE);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.topMargin = dp(10);
            acts.addView(pin, bl);
            pin.setOnClickListener(v -> {
                acts.removeAllViews();
                acts.addView(pinPad(() -> fin[0].done("pin")), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            });
        }
        if (acts.getChildCount() > 0) {
            box.addView(acts, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            boxUsed = true;
        }
        if (boxUsed) {
            box.setBackgroundColor(0xB0000000);
            root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        }

        int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (test || c.shortWindow()) flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;      // long windows let the screen go off (battery)
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.OPAQUE);
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            return false;
        }
        overlay = root;
        overlayKind = kind;
        overlayTest = true;                      // the check loop must not take it away early
        root.requestFocus();
        if (withClock) {
            if (!video && !picture) toClock.run();
            else if (picture) h.postDelayed(toClock, 6_000);
            else h.postDelayed(toClock, 60_000);                               // a video that never ends
        }

        // when the buttons come
        if (c.okSec < 0) {
            if (!video) h.postDelayed(showActs, 5_000);
            else h.postDelayed(showActs, 30_000);                             // a video that never ends
        } else if (c.okSec == 0) showActs.run();
        else h.postDelayed(showActs, c.okSec * 1000L);
        // how long it stays
        if (clip && !withClock) h.postDelayed(() -> fin[0].done("auto"), video ? 60_000 : picture ? 6_000 : 3_500);
        else if ("secs".equals(c.stay)) h.postDelayed(() -> fin[0].done("auto"), c.secs * 1000L);
        return true;
    }

    /** 🔢 Mom's / Dad's PIN (the Guard PIN) typed on the window's own keypad. */
    private View pinPad(Runnable ok) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        final TextView shown = new TextView(this);
        shown.setText("PIN");
        shown.setTextColor(Color.WHITE);
        shown.setTextSize(22);
        shown.setGravity(Gravity.CENTER);
        v.addView(shown, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final StringBuilder typed = new StringBuilder();
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"✖", "0", "✓"}};
        for (String[] r : keys) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (String k : r) {
                Button b = button(k, "✓".equals(k) ? 0xFFE9A85A : 0x40FFFFFF, "✓".equals(k) ? 0xFF3A2208 : Color.WHITE);
                b.setOnClickListener(x -> {
                    if ("✖".equals(k)) typed.setLength(0);
                    else if ("✓".equals(k)) {
                        String pin = Prefs.get(this, "pin");
                        if (!pin.isEmpty() && pin.equals(typed.toString())) {
                            ok.run();
                            return;
                        }
                        typed.setLength(0);
                        shown.setText("Wrong PIN");
                        return;
                    } else if (typed.length() < 12) typed.append(k);
                    StringBuilder dots = new StringBuilder();
                    for (int i = 0; i < typed.length(); i++) dots.append("● ");
                    shown.setText(typed.length() == 0 ? "PIN" : dots.toString().trim());
                });
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                bl.setMargins(dp(4), dp(6), dp(4), 0);
                row.addView(b, bl);
            }
            v.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return v;
    }

    /** 🧊 / 🚫 / ☀️: Dad's 9:16 video full screen; by default it closes by itself when it ends. */
    void showClip(String key) {
        showClip(key, false);
    }

    void showClip(String key, boolean test) {
        if (!Settings.canDrawOverlays(this)) return;
        String kind = "goodmorning".equals(key) ? "morning" : key;
        Pop c = Pop.of(cfgNow, kind);
        if (!c.on && !test) return;
        String fb = "cheat".equals(key) ? "🚫\n\nNo cheating!\n\nDad sees this." : "goodmorning".equals(key) ? "☀️\n\nGood morning!" : "🧊\n\nLocked.\n\nEnglish first.";
        if (showWin(kind, key, new File(getFilesDir(), key + ".mp4"), fb, 30, "", "", c, test, null, null, "OK", null))
            clipUntil = System.currentTimeMillis() + 29_000;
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

    /** 💬 Mom's / Dad's message: their GIF / MP4 full screen, the title and text at the bottom, OK after 3 s (by default). */
    void showMsg(JSONObject m, File media) {
        if (!Settings.canDrawOverlays(this)) return;
        Pop c = Pop.of(cfgNow, "msg");
        if (!c.on) {                                                            // Mom / Dad switched message pop-ups off
            Msg.seen(this, m);
            return;
        }
        if (overlay != null) {
            if (!Pop.isState(overlayKind)) return;                              // something else is on screen: next check
            removeOverlay();                                                    // a message beats the night / lock window; that one comes back after it
            stickyDue = true;
        }
        String kind = m.optString("kind", "msg");
        String ic = "gift".equals(kind) ? "🎁" : "no".equals(kind) ? "❌" : "lock".equals(kind) ? "🔒" : "unlock".equals(kind) ? "🔓" : "💬";
        Button[] go = null;
        if (m.optBoolean("local", false)) {                                     // ⏰ last chance: straight into Word Shredder
            Button b = button("▶  Do my session now", 0xFFE9A85A, 0xFF3A2208);
            b.setOnClickListener(v -> {
                Msg.warned(this, m);
                removeOverlay();
                openWordShredder();
            });
            go = new Button[]{b};
        }
        if (showWin("msg", "msg", media, m.optBoolean("local", false) ? "⏰" : ic, 90, m.optString("title", "💬 Message"), m.optString("text", ""), c, false, null, go, "OK", null)) {
            if (m.optBoolean("local", false)) Msg.warned(this, m);              // a ⏰ warning Guard made itself: msgSeen stays
            else Msg.seen(this, m);
        }
    }

    /* ---------- 🌙 🔒 ⛔ the night / lock / punishment window ---------- */
    /** 📞 a call or the alarm clock: no window may be in the way. */
    private boolean phoneBusy() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            int m = am.getMode();
            if (m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION) return true;
            for (AudioPlaybackConfiguration pc : am.getActivePlaybackConfigurations()) {
                int u = pc.getAudioAttributes().getUsage();
                if (u == AudioAttributes.USAGE_ALARM || u == AudioAttributes.USAGE_NOTIFICATION_RINGTONE) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** The lock that holds now, from the rules themselves (Dad's lock / unlock counts at once, not at the next check). */
    private static String liveLock(JSONObject cfg, String lw) {
        JSONObject ctl = cfg.optJSONObject("control");
        if (ctl == null) return null;
        long now = System.currentTimeMillis();
        if (now < ctl.optLong("freeUntil", 0)) return null;
        if ("lock".equals(ctl.optString("mode", "off"))) return ctl.optString("by", "Dad") + " locked the phone";
        if (now < ctl.optLong("lockUntil", 0)) return lw.contains("locked the phone until") ? lw : ctl.optString("lockBy", "Dad") + " locked the phone";
        if ("English first".equals(lw) || "No game time left".equals(lw)) return lw;
        return null;
    }

    /** Every 4 s: which window should be on screen (night, lock, punishment), and is it time to show it? */
    private void stickyCheck() {
        JSONObject cfg = cfgNow;
        if (cfg == null) return;
        SharedPreferences p = Prefs.p(this);
        long now = System.currentTimeMillis();
        String kind = null, why = "";
        if (Control.sleepState(cfg) == 1) {
            kind = "night";
            why = "Sleep time";
        } else {
            if (cfg != punCfg || now - punAt > 20_000) {                           // a long punishment is slow to count: every 20 s is enough
                punCfg = cfg;
                punAt = now;
                punWhy = Pun.why(cfg);
            }
            String pun = punWhy;
            String lock = pun == null ? liveLock(cfg, p.getString("lockWhy", "")) : null;
            if (pun != null) {
                kind = "pun";
                why = pun;
            } else if (lock != null) {
                kind = "lock";
                why = lock;
            }
        }
        String key = kind == null ? "" : kind + "|" + why;
        if ("pun".equals(kind)) punSeenAt = now;
        if (!key.equals(stickyKey)) {                                             // a new night / lock / punishment (or it ended)
            boolean punOver = stickyKey != null && stickyKey.startsWith("pun|") && now - punSeenAt < 60_000
                && (kind == null || "lock".equals(kind));                          // ⏱ the punishment Guard just saw is over (not paused for the night, not long ago)
            String owner = ownerOf(stickyKey == null ? "" : stickyKey.substring(Math.min(4, stickyKey.length())));
            if (punOver && overlay != null && "pun".equals(overlayKind) && punClockEnd != null) punClockEnd.run();   // the clock is on screen: the ice cracks there
            else {
                if (overlay != null && Pop.isState(overlayKind)) removeOverlay();
                if (punOver) showPunEnd(cfg, owner);
            }
            boolean first = stickyKey == null;                                     // Guard's first start: no window for a night that was already running
            stickyKey = key;
            p.edit().putString("stickyKey", key).apply();
            stickyKind = kind;
            stickyWhy = why;
            stickyDue = kind != null && !first;
            stickyShownAt = 0;
            stickyNextAt = 0;
            stickyHideUntil = 0;
        }
        if (kind == null) return;
        Pop c = Pop.of(cfg, kind);
        boolean showing = overlay != null && kind.equals(overlayKind);
        boolean english = "lock".equals(kind) && p.getBoolean("sessRun", false);   // he is doing English right now: no lock window over it
        if (!c.on || english) {
            if (showing) removeOverlay();
            return;
        }
        if (showing) {
            if (phoneBusy()) {                                                       // a call / the alarm: away now, back afterwards
                removeOverlay();
                stickyDue = true;
            }
            return;
        }
        if ("every".equals(c.again) && stickyShownAt > 0 && now >= stickyNextAt) stickyDue = true;
        if (!stickyDue || now < stickyHideUntil || overlay != null || !Settings.canDrawOverlays(this) || phoneBusy()) return;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return;                             // screen off: it shows when he switches it on
        stickyDue = false;
        stickyShownAt = now;
        stickyNextAt = now + ("secs".equals(c.stay) ? c.secs * 1000L : 0) + c.every * 60_000L;
        showSticky(kind, c, why);
    }

    private static String ownerOf(String why) {
        return why != null && why.toLowerCase().startsWith("mom") ? "Mom" : "Dad";
    }

    /** ⏱ The punishment just ended and no clock was on screen: a short window, the clock at 0:00:00 cracks, then "punishment: unlocked". */
    private void showPunEnd(JSONObject cfg, String owner) {
        Pop c = Pop.of(cfg, "pun");
        if (!c.on || overlay != null || !Settings.canDrawOverlays(this) || phoneBusy()) return;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return;
        clockLeft = 1;
        clockOwner = owner;
        showWin("pun", "pun", null, "🔓", 90, "🔓 " + owner + "'s punishment is over", "", c, false, null, null, "OK", null);
    }

    /** 💥 the clock reached 0 (or Mom / Dad ended the punishment): the ice cracks, then Mom's / Dad's "punishment: unlocked" video, then the window goes. */
    private void punFree(FrameLayout root, PunClock pc, Closed fin, String owner) {
        if (overlay != root || pc.cracking()) return;
        punAt = 0;                                                                 // count the punishment again at the next check
        pc.crack(() -> {
            if (overlay != root) return;
            root.removeAllViews();
            File f = new File(getFilesDir(), ("Mom".equals(owner) ? "mom" : "dad") + "_pun_off.mp4");
            if (f.exists() && f.length() > 0) {
                VideoView vv = new VideoView(this);
                root.addView(vv, full());
                vv.setOnPreparedListener(mp -> {
                    try {
                        if (!Pop.of(cfgNow, "pun").sound) mp.setVolume(0f, 0f);
                    } catch (Exception ignored) {
                    }
                });
                vv.setOnCompletionListener(mp -> h.postDelayed(() -> fin.done("auto"), 1_500));
                vv.setOnErrorListener((mp, what, extra) -> {
                    h.postDelayed(() -> fin.done("auto"), 3_000);
                    return true;
                });
                vv.setVideoPath(f.getAbsolutePath());
                vv.start();
                h.postDelayed(() -> fin.done("auto"), 30_000);
            } else h.postDelayed(() -> fin.done("auto"), 5_000);
            TextView t = new TextView(this);
            t.setText(f.exists() && f.length() > 0 ? "🔓 Punishment over: you're free!" : "🔓\n\nPunishment over!\n\nYou're free.");
            t.setTextColor(Color.WHITE);
            t.setTextSize(f.exists() && f.length() > 0 ? 22 : 34);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(16), dp(12), dp(16), dp(36));
            if (f.exists() && f.length() > 0) {
                t.setBackgroundColor(0xB0000000);
                root.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
            } else root.addView(t, full());
        });
    }

    /** The window's video: 🌙 goodnight.mp4 · 🔒 LOCK ON · ⛔ the punishment's own video (Studio → Punishments), else Mom's / Dad's "punishment: locked". */
    private File stickyMedia(String kind, JSONObject cfg) {
        if ("night".equals(kind)) return new File(getFilesDir(), "goodnight.mp4");
        if ("lock".equals(kind)) return new File(getFilesDir(), "lock_on.mp4");
        try {
            JSONObject cur = Pun.current(cfg);
            if (cur == null) return null;
            JSONArray types = new JSONArray(Prefs.p(this).getString("punTypes", "[]"));
            for (int i = 0; i < types.length(); i++) {
                JSONObject t = types.optJSONObject(i);
                if (t == null || !cur.optString("type", "").equals(t.optString("id")) || t.optString("video", "").isEmpty()) continue;
                File f = Msg.media(this, new JSONObject().put("url", Prefs.get(this, "site") + t.optString("video")));
                if (f != null) return f;
            }
            return new File(getFilesDir(), (cur.optString("by", "Dad").toLowerCase().startsWith("mom") ? "mom" : "dad") + "_pun_on.mp4");
        } catch (Exception e) {
            return null;
        }
    }

    private void showSticky(String kind, Pop c, String why) {
        final JSONObject cfg = cfgNow;
        bg.execute(() -> {
            final File f = stickyMedia(kind, cfg);                                 // may download (punishment video): not on the main thread
            final long left = "pun".equals(kind) ? Pun.left(cfg) : 0;              // ⏱ the clock after the video
            h.post(() -> {
                if (!kind.equals(stickyKind) || !why.equals(stickyWhy) || overlay != null) {
                    stickyDue = true;
                    return;
                }
                boolean night = "night".equals(kind), pun = "pun".equals(kind), clip = "clip".equals(c.stay);
                String title = clip ? "" : night ? "🌙 Sleep time" : pun ? "⛔ " + why : "🔒 " + why;
                String fb = night ? "🌙\n\nGood night!\n\nThe phone sleeps now." : (pun ? "⛔\n\n" : "🔒\n\n") + why;
                Button[] now = null;
                if (!clip) {
                    Button call = button("📞 Phone", 0x40FFFFFF, Color.WHITE);            // calls must always work: away for 2 min
                    call.setOnClickListener(v -> {
                        removeOverlay();
                        stickyHideUntil = System.currentTimeMillis() + 2 * 60_000L;
                        stickyDue = true;
                        try {
                            startActivity(new Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Exception ignored) {
                        }
                    });
                    Button eng = null;
                    if ("English first".equals(why) || "No game time left".equals(why)) {
                        eng = button("▶ English", 0xFFE9A85A, 0xFF3A2208);
                        eng.setOnClickListener(v -> {
                            removeOverlay();
                            stickyHideUntil = System.currentTimeMillis() + 5 * 60_000L;   // time to start a session (then the window stays away)
                            stickyDue = true;
                            openWordShredder();
                        });
                    }
                    now = new Button[]{call, eng};
                }
                if (pun && left > 0) {
                    clockLeft = left;
                    clockOwner = ownerOf(why);
                }
                showWin(kind, night ? "goodnight" : kind, f, fb, 30, title, clip ? "" : Control.hint(kind, why), c, false, now, null, "OK", how -> {
                    if ("pin".equals(how)) {                                       // Mom / Dad opened it with the PIN: away for 30 min
                        stickyHideUntil = System.currentTimeMillis() + 30 * 60_000L;
                        stickyDue = true;
                    }
                });
            });
        });
    }

    /** 🌙 Sleep time starts / ends: lock / unlock the apps at once. ☀️ It ends → Goodmorning.mp4 once, the first time he switches the screen on. (Good night is the night window above.) */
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
            if (st == 1 && (was == 0 || was == 2)) e.putLong("gmDue", 0);                                  // sleep starts (or the free time ran out)
            else if (st == 0 && (was == 1 || was == 2)) e.putLong("gmDue", now);                           // morning
            e.putLong("lastCheck", 0).apply();
            if (was != -2) loop();                                          // lock / unlock the apps now, not at the next check
        }
        if (overlay != null || !Settings.canDrawOverlays(this)) return;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return;                       // screen off: plays when he switches it on
        long gm = p.getLong("gmDue", 0);
        if (gm > 0) {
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
            if ("alert".equals(overlayKind) && !overlayTest) removeOverlay();     // the session started or is done: take the alert away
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
        Pop c = Pop.of(cfgNow, "alert");
        if (!c.on && !test) return;
        SharedPreferences p = Prefs.p(this);
        String today = Checker.today();
        if (!test) {
            int n = today.equals(p.getString("alertDay", "")) ? p.getInt("alerts", 0) : 0;
            p.edit().putLong("lastAlert", System.currentTimeMillis()).putString("alertDay", today).putInt("alerts", n + 1).apply();
        }
        Button go = button("▶  Start my English now", 0xFFE9A85A, 0xFF3A2208);
        go.setOnClickListener(v -> {
            removeOverlay();
            openWordShredder();
        });
        if (showWin("alert", "alert", new File(getFilesDir(), "alert.mp4"), "🚨\n\nEnglish time!\n\nYour session is waiting.\nThis is not a request.", 28, "", "", c, test,
            null, new Button[]{go}, test ? "Close the test" : "OK, again in " + every + " min", null))
            overlayTest = test;                                              // the check loop takes a real alert away when the session starts
    }

    private void removeOverlay() {
        if (overlay == null) return;
        try {
            wm.removeView(overlay);
        } catch (Exception ignored) {
        }
        overlay = null;
        overlayTest = false;
        overlayKind = "";
        punClockEnd = null;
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
