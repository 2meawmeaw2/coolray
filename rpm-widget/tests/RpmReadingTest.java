package com.coolray.rpm;

public final class RpmReadingTest {
    private static void expect(Integer expected, Integer raw, Integer validity) {
        Integer actual = RpmReading.decode(raw, validity);
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(raw + "/" + validity + " -> " + actual);
    }
    public static void main(String[] args) {
        expect(711, 2842, 0); // Measured idle, independently checked against cluster ~0.7 x 1000.
        expect(0, 0, 0);
        expect(2000, 8000, 0);
        expect(8000, 32000, 0);
        expect(null, 65535, 0);
        expect(null, -1, 0);
        expect(null, 2842, 1);
        expect(null, 2842, null);
        expect(null, null, 0);
        System.out.println("RPM conversion and invalid-signal checks passed");
    }
}
