package com.wordshredder.guard;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

/** Guard's admin component: after "dpm set-device-owner com.wordshredder.guard/.GuardAdmin" Guard owns the phone's rules. */
public class GuardAdmin extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context c, Intent i) {
        if (Prefs.configured(c)) GuardService.start(c);
    }
}
