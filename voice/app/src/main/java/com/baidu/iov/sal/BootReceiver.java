package com.baidu.iov.sal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || "android.intent.action.QUICKBOOT_POWERON".equals(a)) {
            Log.i("VoiceAssistant", "boot: starting service");
            ctx.startForegroundService(new Intent(ctx, VoiceAssistantService.class));
        }
    }
}
