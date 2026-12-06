package com.wordshredder.guard;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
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
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs all the time (foreground service), checks every minute and shows Dad's alert video over any app. */
public class GuardService extends Service {
    private static final String CH = "guard";
    private static final int NID = 7;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private WindowManager wm;
    private View overlay;
    private boolean overlayTest;
    private volatile boolean busy;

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
        startFg();
        scheduleWatchdog(this);
        h.post(tick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "test".equals(intent.getAction())) h.post(() -> showOverlay(Prefs.p(this).getInt("every", 7), true));
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        removeOverlay();
        bg.shutdownNow();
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
        nm.createNotificationChannel(new NotificationChannel(CH, "Shredder Guard", NotificationManager.IMPORTANCE_LOW));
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
                long every = p.getBoolean("hot", true) ? 60_000L : 10 * 60_000L;   // every minute near his session windows, else every 10 min
                if (now - p.getLong("lastCheck", 0) >= every - 5_000) {
                    Checker.Status s = Checker.check(this);
                    p.edit().putLong("lastCheck", now).putBoolean("hot", s.hot).putInt("every", s.every).apply();
                    h.post(() -> decide(s, canDraw));
                }
                if (now - p.getLong("lastBeat", 0) >= 15 * 60_000L) {
                    Checker.heartbeat(this, canDraw, battery);
                    p.edit().putLong("lastBeat", now).apply();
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

    private void decide(Checker.Status s, boolean canDraw) {
        String text;
        if (!s.alertOn) text = "Alerts are off (Dad's desk → Rules)";
        else if (s.running) text = "Session running: no alerts";
        else if (s.due) text = "English time! Alert every " + s.every + " min until the session is done";
        else text = "Today: " + s.slotsDone + " of " + s.slotsTotal + " sessions done";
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
