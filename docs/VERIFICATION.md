# OBD verification and provenance

## Prior verified prototype

The Android protocol and session prototype originated in [DriveBridge Launcher PR #28](https://github.com/hp8crn9vmd-code/DriveBridge-Launcher/pull/28) at `bc2b86f679ebda639cdf977ff7f9b56428a1acfa`. The standalone app retains the same ELM327 initialization, four SAE J1979 PID decoders, Wi-Fi routing, and foreground session behavior. It adds its own app entry, package `com.drivebridge.obd`, resources, and build configuration.

| Check | Prototype evidence |
| --- | --- |
| Android build and unit tests | [Run 48937987405](https://github.com/hp8crn9vmd-code/DriveBridge-Launcher/actions/runs/48937987405) |
| API 36 simulated adapter and session lifecycle | [API 36 evidence](https://github.com/hp8crn9vmd-code/DriveBridge-Launcher/actions/runs/48937987407/artifacts/16600763243) |
| API 37 simulated adapter, lifecycle, and denial and grant of local-network permission | [API 37 evidence](https://github.com/hp8crn9vmd-code/DriveBridge-Launcher/actions/runs/48937987407/artifacts/16601635412) |

The prototype fixture exercised 40 km/h, 1726 rpm, 83 °C, 50.2% throttle, missing-value handling, disconnect, foreground teardown, and manual reconnect. [The DriveDeck analysis](DriveDeck-OBD-Analysis.ar.md) documents the reference behavior and vehicle catalog findings.

## Standalone checks

The [OBD workflow](https://github.com/hp8crn9vmd-code/OBD/actions/workflows/android.yml) builds the APK, runs the JVM fixtures, checks the package and launchable activity, and boots the same artifact on Android API 36 and 37. The test opens the app through its own launcher intent and repeats the adapter and lifecycle checks. Each emulator job uploads its evidence alongside the build artifact.

Emulator results cover simulated Wi-Fi adapters and ECU replies. Real adapter behavior and vehicle compatibility, including Honda e:NS1 traction-battery values, require hardware validation.
