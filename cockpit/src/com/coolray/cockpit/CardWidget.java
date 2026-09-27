package com.coolray.cockpit;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;

/**
 * Base of the launcher cards (Cards.ALL); one subclass per card, because the
 * launcher offers providers, not layouts. CardService reads the car; this only
 * gives a freshly bound card the current values at once and makes sure the
 * service runs.
 */
public abstract class CardWidget extends AppWidgetProvider {
    @Override public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            if (Cards.anyPlaced(c)) CardService.start(c);
            return;
        }
        super.onReceive(c, intent);
    }

    @Override public void onUpdate(Context c, AppWidgetManager manager, int[] ids) {
        Cards.Card card = Cards.of(getClass());
        Cards.push(c, card, Cards.render(c, card, CardService.shown));
        CardService.start(c);
    }
}
