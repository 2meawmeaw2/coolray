package android.car.hardware.property;

import android.car.hardware.CarPropertyValue;

/** Compile-time stub; see android.car.Car. Checked against the car's android.car.jar. */
public class CarPropertyManager {
    /** Throws IllegalArgumentException when the value's class is not clazz (AOSP P). */
    public <E> CarPropertyValue<E> getProperty(Class<E> clazz, int propId, int area) {
        throw new RuntimeException("stub");
    }
}
