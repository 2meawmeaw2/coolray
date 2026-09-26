package android.car.hardware.property;

import android.car.hardware.CarPropertyValue;

/** Compile-time stub; see android.car.Car. */
public class CarPropertyManager {
    public static final float SENSOR_RATE_ONCHANGE = 0f;

    public interface CarPropertyEventCallback {
        void onChangeEvent(CarPropertyValue value);
        void onErrorEvent(int propId, int areaId);
    }

    public int getIntProperty(int propId, int area) { throw new RuntimeException("stub"); }

    public boolean registerCallback(CarPropertyEventCallback cb, int propId, float rate) {
        throw new RuntimeException("stub");
    }

    public void unregisterCallback(CarPropertyEventCallback cb) { throw new RuntimeException("stub"); }
}
