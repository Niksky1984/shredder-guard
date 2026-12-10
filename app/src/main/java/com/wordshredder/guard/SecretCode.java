package com.wordshredder.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 🔑 *#*#48273#*#* in the phone app opens Guard, even while its icon is hidden. Guard's own menu still asks for Dad's PIN. */
public class SecretCode extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try {
            Intent o = new Intent(c, MainActivity.class);
            o.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(o);
        } catch (Exception ignored) {
        }
    }
}
