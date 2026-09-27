package com.coolray.cockpit;

import android.graphics.Typeface;

/** Cluster colours: always dark, like the instrument panel, whatever the day/night mode. */
final class Palette {
    private Palette() {}

    static final int BG = 0xff07090c;
    static final int TILE = 0xff11151b;
    static final int TRACK = 0xff1f2630;
    static final int TICK = 0xff3a4450;
    static final int TEXT_1 = 0xfff2f4f7;
    static final int TEXT_2 = 0xff8a95a3;
    static final int ACCENT = 0xff2f9bff;   // Flyme blue, a shade lighter for a dark ground
    static final int NEEDLE = 0xffffffff;
    static final int RED = 0xffff4d4f;
    static final int RED_DIM = 0xff4a1c1f;
    static final int AMBER = 0xffffb020;
    static final int GREEN = 0xff34c77b;

    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
}
