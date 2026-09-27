package android.car;

import android.content.Context;
import android.content.ServiceConnection;

/**
 * Compile-time stub. The real class is on the head unit's boot classpath
 * (/system/framework/android.car.jar), so the APK never ships this.
 * Signatures as in drive_assist/car-stubs (checked with javap against the
 * firmware jar).
 */
public final class Car {
    public static final String PROPERTY_SERVICE = "property";

    public static Car createCar(Context context, ServiceConnection serviceConnection) {
        throw new RuntimeException("stub");
    }

    public void connect() throws IllegalStateException { throw new RuntimeException("stub"); }

    public void disconnect() { throw new RuntimeException("stub"); }

    public Object getCarManager(String serviceName) { throw new RuntimeException("stub"); }
}
