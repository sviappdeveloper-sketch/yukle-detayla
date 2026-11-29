package com.mobihome.yukledetayla;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Hatırlatma saati gelince bildirimi gösterir ve sıradaki hatırlatmayı kurar. */
public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && Reminders.ACTION.equals(intent.getAction())) Reminders.show(context);
        Reminders.scheduleNext(context);
    }
}
