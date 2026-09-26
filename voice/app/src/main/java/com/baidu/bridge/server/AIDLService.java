package com.baidu.bridge.server;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import com.baidu.iov.sal.VoiceAssistantService;

/**
 * The system starts this as the Baidu SAL bridge (action com.baidu.iov.sal.AIDLService). Like
 * the app this replaces, it only makes sure the voice service is running.
 */
public final class AIDLService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundService(new Intent(this, VoiceAssistantService.class));
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
