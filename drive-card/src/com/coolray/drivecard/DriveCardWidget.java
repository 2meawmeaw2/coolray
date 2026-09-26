package com.coolray.drivecard;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * The launcher card: current gear and drive mode.
 *
 * DriveCardService reads the car and calls push(); this class only draws.
 * The Flyme launcher re-binds every card with new ids at each start and at
 * each day/night switch (docs/LAUNCHER-WIDGETS.md section 9), so views always
 * go to the whole provider, never to one id.
 */
public class DriveCardWidget extends AppWidgetProvider {

    /** Last raw values read by DriveCardService; null = no reading yet. */
    static volatile Integer gear, mode;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            if (isPlaced(ctx)) DriveCardService.start(ctx);
            return;
        }
        super.onReceive(ctx, intent);
    }

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        push(ctx);
        DriveCardService.start(ctx);
    }

    static boolean isPlaced(Context ctx) {
        return AppWidgetManager.getInstance(ctx)
                .getAppWidgetIds(new ComponentName(ctx, DriveCardWidget.class)).length > 0;
    }

    static void push(Context ctx) {
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.card);
        v.setTextViewText(R.id.card_gear, gearText(gear));
        v.setTextViewText(R.id.card_mode, modeText(ctx, mode));
        AppWidgetManager.getInstance(ctx)
                .updateAppWidget(new ComponentName(ctx, DriveCardWidget.class), v);
    }

    /**
     * CURRENT_GEAR (0x11400401), mapped as DriveMode (com.bjornfree.drivemode)
     * maps it: P R N D, or the gear engaged while driving. 0x400 (7th) is not in
     * DriveMode's table; it is AOSP VehicleGear.GEAR_7.
     */
    static String gearText(Integer g) {
        if (g == null) return "—";
        switch (g) {
            case 0x001: return "N";
            case 0x002: return "R";
            case 0x004: return "P";
            case 0x008: return "D";
            case 0x010: return "1";
            case 0x020: return "2";
            case 0x040: return "3";
            case 0x080: return "4";
            case 0x100: return "5";
            case 0x200: return "6";
            case 0x400: return "7";
            default:    return "—";
        }
    }

    /** DM_FUNC_DRIVE_MODE_SELECT (0x22010100) values, with DriveMode's labels. */
    static String modeText(Context ctx, Integer m) {
        if (m == null) return "—";
        switch (m) {
            case 0x22010101: return ctx.getString(R.string.mode_eco);
            case 0x22010102: return ctx.getString(R.string.mode_comfort);
            case 0x22010103: return ctx.getString(R.string.mode_sport);
            case 0x22010141: return ctx.getString(R.string.mode_adaptive);
            default:         return "—";
        }
    }
}
