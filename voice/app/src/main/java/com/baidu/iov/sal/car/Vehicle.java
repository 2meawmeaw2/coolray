package com.baidu.iov.sal.car;

import android.car.Car;
import android.car.hardware.property.CarPropertyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.util.Log;

/**
 * CarPropertyManager access. Connects the way drive_assist's CarAccess does on this unit
 * (createCar + connect + wait). Writes do not check isPropertyAvailable(): on the IHU624G the
 * areas that work are not always the declared ones (HVAC temp works on undeclared area 1).
 */
public final class Vehicle {
    private static final String TAG = "VoiceVehicle";

    /** VehicleProperty PERF_VEHICLE_SPEED, km/h. */
    public static final int SPEED = 291504647;

    private volatile Car car;
    private volatile CarPropertyManager cpm;
    /** Recording sessions (car-voice.sh record on): writes are logged, not sent; reads still work. */
    private volatile boolean dryRun;

    public void setDryRun(boolean on) { dryRun = on; }

    public boolean connect(Context ctx) {
        disconnect();
        try {
            car = Car.createCar(ctx, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) {}
                @Override public void onServiceDisconnected(ComponentName n) {
                    Log.i(TAG, "car service disconnected");
                    cpm = null;
                }
            });
            car.connect();
            for (int i = 0; i < 60 && !car.isConnected(); i++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { return false; }
            }
            if (!car.isConnected()) { Log.w(TAG, "car did not connect"); return false; }
            cpm = (CarPropertyManager) car.getCarManager(Car.PROPERTY_SERVICE);
            return cpm != null;
        } catch (Throwable t) {
            Log.w(TAG, "connect failed: " + t);
            return false;
        }
    }

    public void disconnect() {
        try { if (car != null) car.disconnect(); } catch (Throwable ignored) {}
        car = null;
        cpm = null;
    }

    public boolean ready() { return cpm != null; }

    public Integer getInt(int prop, int area) {
        try { return cpm == null ? null : cpm.getIntProperty(prop, area); }
        catch (Throwable t) { Log.w(TAG, "get " + prop + "/" + area + ": " + t); return null; }
    }

    public Float getFloat(int prop, int area) {
        try { return cpm == null ? null : cpm.getFloatProperty(prop, area); }
        catch (Throwable t) { Log.w(TAG, "get " + prop + "/" + area + ": " + t); return null; }
    }

    public Boolean getBool(int prop, int area) {
        try { return cpm == null ? null : cpm.getBooleanProperty(prop, area); }
        catch (Throwable t) { Log.w(TAG, "get " + prop + "/" + area + ": " + t); return null; }
    }

    public boolean setInt(int prop, int area, int v) {
        Log.i(TAG, (dryRun ? "dry-run set " : "set ") + prop + "/" + area + " = " + v);
        if (dryRun) return true;
        try { if (cpm == null) return false; cpm.setIntProperty(prop, area, v); return true; }
        catch (Throwable t) { Log.w(TAG, "set " + prop + "/" + area + ": " + t); return false; }
    }

    public boolean setFloat(int prop, int area, float v) {
        Log.i(TAG, (dryRun ? "dry-run set " : "set ") + prop + "/" + area + " = " + v);
        if (dryRun) return true;
        try { if (cpm == null) return false; cpm.setFloatProperty(prop, area, v); return true; }
        catch (Throwable t) { Log.w(TAG, "set " + prop + "/" + area + ": " + t); return false; }
    }

    public boolean setBool(int prop, int area, boolean v) {
        Log.i(TAG, (dryRun ? "dry-run set " : "set ") + prop + "/" + area + " = " + v);
        if (dryRun) return true;
        try { if (cpm == null) return false; cpm.setBooleanProperty(prop, area, v); return true; }
        catch (Throwable t) { Log.w(TAG, "set " + prop + "/" + area + ": " + t); return false; }
    }

    /**
     * True only when the speed reads below the limit. An unreadable speed counts as moving:
     * the Russian app let a failed read (-1) through, which would open the trunk at speed.
     */
    public boolean slowerThan(float kmh) {
        Float s = getFloat(SPEED, 0);
        return s != null && s >= 0 && s < kmh;
    }
}
