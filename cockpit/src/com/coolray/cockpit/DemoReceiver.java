package com.coolray.cockpit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Switches the simulated drive (Demo) on or off, on a laptop emulator only:
 *
 *   adb shell am broadcast -n com.coolray.cockpit/.DemoReceiver --ez on true
 *   adb shell am broadcast -n com.coolray.cockpit/.DemoReceiver --ez on false
 *
 * Refused on the car, whoever sends it.
 */
public final class DemoReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        if (Demo.onCar()) {
            Log.w("CockpitCards", "simulated drive refused: this is the car");
            return;
        }
        boolean on = intent.getBooleanExtra("on", true);
        Demo.set(c, on);
        Log.i("CockpitCards", "simulated drive " + (on ? "on" : "off"));
        if (Cards.anyPlaced(c)) CardService.start(c);
    }
}
