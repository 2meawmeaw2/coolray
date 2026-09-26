package android.car;

import android.content.Context;
import android.content.ServiceConnection;

/** Compile-time stub; the car's android.car.jar provides the real class. */
public final class Car {
    public static final String PROPERTY_SERVICE = "property";

    private Car() { throw new RuntimeException("stub"); }

    public static Car createCar(Context context, ServiceConnection serviceConnection) {
        throw new RuntimeException("stub");
    }

    public void connect() throws IllegalStateException { throw new RuntimeException("stub"); }

    public void disconnect() { throw new RuntimeException("stub"); }

    public boolean isConnected() { throw new RuntimeException("stub"); }

    public Object getCarManager(String serviceName) { throw new RuntimeException("stub"); }
}
