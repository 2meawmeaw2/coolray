package com.coolray.rpm;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** The standalone AppWidget in the stock Flyme card row. */
public final class RpmWidget extends AppWidgetProvider {
    static volatile Integer rpm;
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            if (isPlaced(context)) { push(context); RpmWidgetService.start(context); }
            return;
        }
        super.onReceive(context, intent);
    }
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        push(context);
        RpmWidgetService.start(context);
    }
    static boolean isPlaced(Context context) {
        return AppWidgetManager.getInstance(context).getAppWidgetIds(new ComponentName(context, RpmWidget.class)).length > 0;
    }
    static void push(Context context) {
        Integer value = rpm;
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.rpm_card);
        views.setTextViewText(R.id.rpm_value, value == null ? "—" : String.valueOf(value));
        views.setTextViewText(R.id.rpm_title, context.getString(value == null ? R.string.unavailable : R.string.engine_speed));
        views.setProgressBar(R.id.rpm_bar, 8000, value == null ? 0 : value, false);
        views.setContentDescription(R.id.rpm_card, context.getString(R.string.engine_speed) + ": " +
                (value == null ? context.getString(R.string.unavailable) : value + " RPM"));
        AppWidgetManager.getInstance(context).updateAppWidget(new ComponentName(context, RpmWidget.class), views);
    }
}
