# The head unit

Everything below was read off a real vehicle with `adb`.

## Identity

| Property | Value |
|---|---|
| `ro.product.model` / `device` / `name` | `IHU624G` / `IHU624G` / `250060` |
| `ro.build.version.release` / `sdk` | **9** / **28** |
| `ro.build.fingerprint` | `GEELY/full_IHU624G/IHU624G:9/PQ2A.190405.003/412:user/test-keys` |
| `ro.board.platform` | `ecarxp` (MediaTek) |
| `ro.boot.hardware` | `xecarx` |
| `ro.build.characteristics` | `carcorder` |
| Screen | 1920x1080, density 160 (1dp = 1px) |
| UI layer | Flyme Auto (`com.flyme.auto.*`) + Geely apps (`com.geely.*`) |

Running services include `ecarx_core_server` and `vendor.vehicle-hal-2.0`.

## Why sideloading gets system privileges

Three facts combine, and all three were verified:

```
ro.build.tags                   = test-keys
ro.control_privapp_permissions  = (empty)
ro.secure                       = 0
ro.debuggable                   = 1
```

**1. The firmware is signed with the public AOSP test key.**

Pulling `/system/framework/framework-res.apk` and reading its certificate:

```
Owner:  CN=Android, O=Android, L=Mountain View
SHA256: C8:A2:E9:BC:CF:59:7C:2F:B6:DC:66:BE:E2:93:FC:13:
        F2:FC:47:EC:77:BC:6B:2B:0D:52:C1:1F:51:19:2A:B8
```

That is the platform key published in AOSP
(`build/target/product/security/platform.pk8`). Anyone can sign with it.
Consequence: an APK declaring `android:sharedUserId="android.uid.system"` and
signed with that key is accepted as **UID 1000**.

Confirmed in practice — a helper app installed this way reports:

```
userId=1000
sharedUser=SharedUserSetting{android.uid.system/1000}
```

**2. Privileged-permission enforcement is off.**

`ro.control_privapp_permissions` is empty, so `signature|privileged` car
permissions are granted to any APK that requests them. A plain debug-signed app
(normal UID) was confirmed holding:

```
android.car.permission.CAR_POWERTRAIN: granted=true
android.car.permission.CAR_ENERGY:     granted=true
```

**3. No root or `/system` modification is needed** for any of the above.

## Security implications

This is worth stating plainly, especially for anything commercial.

Any application installed on this unit can reach, without a permission prompt:

- Continuous GPS — home, work, routes, timings
- Vehicle telemetry via the adapt layer
- Exterior cameras through the EVS HAL, below the framework's camera indicators
- The home Wi-Fi network the car joins when parked

The platform provides **no meaningful barrier**. The only control is what gets
installed. For a product, that means the supply chain — build provenance,
signing, update channel — is the entire security model.

## The two APIs for vehicle data

Both exist; they are not interchangeable.

**1. `android.car.CarPropertyManager`** — standard Android Automotive. Works for
properties declared in `getPropertyList()`. Writes return `void`, so a rejected
write is indistinguishable from a successful one.

**2. ECARX adapt layer** — `/system/framework/AdapterAPI.jar`, package
`com.ecarx.xui.adaptapi`. This is what the OEM's own apps use.

```java
ICar car        = Car.create(ctx);
ICarFunction fn = car.getICarFunction();

boolean ok      = fn.setFunctionValue(functionId, value);        // returns success
boolean ok      = fn.setFunctionValue(functionId, zone, value);
int     v       = fn.getFunctionValue(functionId);
int[]   legal   = fn.getSupportedFunctionValue(functionId);      // null if unavailable
int[]   zones   = fn.getSupportedFunctionZones(functionId);
FunctionStatus s= fn.isFunctionSupported(functionId);
```

`FunctionStatus` is an enum: **`active | notactive | notavailable | error`**.

`setFunctionValue` **returns a boolean**, which makes it the only write path that
can report failure. Prefer it over `setIntProperty` wherever a function id exists.

### Critical: the two id spaces overlap confusingly

Some ids work with both APIs, some with only one, and **function values are a
separate namespace again**. Example, measured:

```
HVAC fan:  functionId 0x15400500
           legal values [0, 0x10020001 … 0x10020008]   (off + 8 speeds)
```

The id and its values share no structure. Never infer one from the other, and
never assume an id valid in one API is valid in the other.

## Extracting the constants yourself

```bash
adb pull /system/framework/AdapterAPI.jar
unzip -o AdapterAPI.jar -d api_x
$ANDROID_SDK/build-tools/34.0.0/dexdump -f api_x/classes.dex > dump.txt

# 1372 classes. Find constants by name:
grep -A3 "name          : '.*DRIVE_MODE.*'" dump.txt
```

`AdapterAPIImpl.jar` sits beside it and contains the implementation.

Note that this jar is a **shared Geely platform library**. A constant existing in
it does not mean the function is enabled on this vehicle — always confirm with
`isFunctionSupported`.
