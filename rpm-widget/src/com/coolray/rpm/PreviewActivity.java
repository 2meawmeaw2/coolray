package com.coolray.rpm;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;

/** Developer preview for testing telemetry before changing the launcher slot. */
public final class PreviewActivity extends Activity {
    private RpmView view;
    private RpmSource source;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        view = new RpmView(this);
        root.addView(view, new FrameLayout.LayoutParams(432, 176, Gravity.CENTER));
        setContentView(root);
    }
    @Override public void onResume() {
        super.onResume();
        source = new RpmSource(this, view::setRpm);
    }
    @Override public void onPause() {
        if (source != null) { source.close(); source = null; }
        super.onPause();
    }
}
