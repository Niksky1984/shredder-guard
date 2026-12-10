package com.wordshredder.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts Guard after a restart, an update, and every 15 minutes (watchdog) in case the system stopped it. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Control.syncIcon(c);
        if (Prefs.configured(c)) GuardService.start(c);
    }
}
