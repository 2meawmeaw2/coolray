package com.coolray.rpm;

/** Geely EMS quarter-RPM signal. Invalid readings must never look like engine-off. */
public final class RpmReading {
    private RpmReading() {}
    public static Integer decode(Integer raw, Integer validity) {
        if (raw == null || validity == null || validity != 0 || raw < 0 || raw > 32000) return null;
        return Math.round(raw / 4f);
    }
}
