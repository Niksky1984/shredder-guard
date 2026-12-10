package com.wordshredder.guard;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;

/** Setup screen: paste Dad's code once, give the 4 permissions, test. Changing it later needs Dad's PIN. */
public class MainActivity extends Activity {
    private LinearLayout box;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0B1722);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(28), dp(20), dp(28));
        sv.addView(box);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Prefs.configured(this)) GuardService.start(this);
        build();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0, dp(6), 0, dp(6));
        box.addView(t);
        return t;
    }

    private Button button(String s, boolean done, View.OnClickListener on) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(done ? 0xFF6FE3A5 : Color.WHITE);
        GradientDrawable d = new GradientDrawable();
        d.setColor(done ? 0xFF16382C : 0xFF1C3449);
        d.setCornerRadius(dp(14));
        b.setBackground(d);
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setOnClickListener(on);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        box.addView(b, lp);
        return b;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private void build() {
        box.removeAllViews();
        text("🛡️ Shredder Guard", 28, Color.WHITE);
        if (!Prefs.configured(this)) {
            text("Paste the Guard code from Dad's desk (Setup → 4 · Shredder Guard).", 16, 0xFFB9C9DC);
            final EditText et = new EditText(this);
            et.setHint("WSG1:…");
            et.setMinLines(3);
            et.setTextColor(Color.WHITE);
            et.setHintTextColor(0xFF6F8399);
            box.addView(et);
            button("Save", false, v -> {
                String err = Prefs.saveCode(this, et.getText().toString());
                if (err != null) {
                    toast(err);
                    return;
                }
                GuardService.start(this);
                build();
            });
            return;
        }
        SharedPreferences p = Prefs.p(this);
        String pkg = getPackageName();
        boolean overlay = Settings.canDrawOverlays(this);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean battery = pm != null && pm.isIgnoringBatteryOptimizations(pkg);
        boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        long at = p.getLong("statusAt", 0);
        text(p.getString("statusText", "Starting…"), 17, 0xFFFFD166);
        text(at > 0 ? "Last check: " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(at)) : "Not checked yet", 13, 0xFF8FA3C0);

        boolean owner = Control.isOwner(this);
        String lw = p.getString("lockWhy", "");
        text(owner ? "📱 Phone control: ON" + (lw.isEmpty() ? " · apps free now" : " · 🔒 " + lw) : "📱 Phone control: not set up (needs the PC setup once, see README)", 14, owner ? 0xFF6FE3A5 : 0xFF8FA3C0);

        text("Make it work (do all 5 once):", 16, Color.WHITE);
        button((overlay ? "✅ " : "1. ") + "Allow “Display over other apps”", overlay, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + pkg)));
            } catch (Exception e) {
                appDetails();
            }
        });
        button((notif ? "✅ " : "2. ") + "Allow notifications", notif, v -> {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        });
        button((battery ? "✅ " : "3. ") + "Battery: no restrictions", battery, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + pkg)));
            } catch (Exception e) {
                appDetails();
            }
        });
        button("4. Xiaomi / Redmi: allow Autostart", false, v -> autostart());
        boolean usage = Usage.hasAccess(this);
        button((usage ? "✅ " : "5. ") + "Allow “Usage access” (blocked apps, phone usage)", usage, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            } catch (Exception e) {
                appDetails();
            }
        });
        text("On Redmi also: Settings → Apps → Shredder Guard → Battery saver → No restrictions.", 13, 0xFF8FA3C0);

        button("🧪 Test the alert now", false, v -> {
            if (!Settings.canDrawOverlays(this)) {
                toast("Do step 1 first.");
                return;
            }
            try {
                startService(new Intent(this, GuardService.class).setAction("test"));
            } catch (Exception e) {
                toast("Could not start the test.");
            }
        });
        button("🧪 Test: blocked app (Yeti)", false, v -> testClip("testyeti"));
        button("🧪 Test: no cheating", false, v -> testClip("testcheat"));
        button("🔒 Dad: change or remove (PIN)", false, v -> askPin());
        text("Guard " + Checker.VERSION + " · " + Prefs.get(this, "owner"), 12, 0xFF6F8399);
    }

    private void testClip(String action) {
        if (!Settings.canDrawOverlays(this)) {
            toast("Do step 1 first.");
            return;
        }
        try {
            startService(new Intent(this, GuardService.class).setAction(action));
        } catch (Exception e) {
            toast("Could not start the test.");
        }
    }

    private void appDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) {
        }
    }

    private void autostart() {
        String[][] places = {
            {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            {"com.miui.securitycenter", "com.miui.powercenter.PowerSettings"},
        };
        for (String[] c : places) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(c[0], c[1]));
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        toast("Not a Xiaomi phone, or the screen moved: open the app's settings and look for Autostart.");
        appDetails();
    }

    private void askPin() {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setHint("PIN");
        new AlertDialog.Builder(this)
            .setTitle("Dad's PIN")
            .setView(et)
            .setPositiveButton("OK", (d, w) -> {
                String pin = Prefs.get(this, "pin");
                if (pin.isEmpty() || !pin.equals(et.getText().toString().trim())) {
                    toast("Wrong PIN.");
                    return;
                }
                new AlertDialog.Builder(this)
                    .setTitle("Shredder Guard")
                    .setItems(new String[]{"Enter a new code", "Remove the setup (alerts stop)", "Release phone control (Device Owner off)"}, (d2, which) -> {
                        if (which == 2) {
                            Control.release(this);
                            toast("Phone control released. Guard is a normal app now.");
                            build();
                            return;
                        }
                        Prefs.clear(this);
                        if (which == 1) stopService(new Intent(this, GuardService.class));
                        build();
                    })
                    .show();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }
}
