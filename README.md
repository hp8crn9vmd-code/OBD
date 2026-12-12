# DriveBridge OBD

DriveBridge OBD is a standalone Android app with the package ID `com.drivebridge.obd`. It opens the diagnostics screen from its own app icon. It uses standard, read-only OBD-II current-data requests through a local ELM327 Wi-Fi adapter.

While parked, join your adapter's Wi-Fi, open DriveBridge OBD, enter the adapter's IPv4 address and TCP port, and connect. Speed, engine speed, coolant temperature, and throttle position appear as the ECU reports them. The session ends when the app goes to the background. On Android 17, the app asks for local-network access before connecting.

## Build and test

The project uses JDK 17 or later, Android SDK 37 and Android Build Tools 37.0.0. The minimum runtime version is Android 13.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is produced at `app/build/outputs/apk/debug/app-debug.apk`. The [OBD workflow](https://github.com/hp8crn9vmd-code/OBD/actions/workflows/android.yml) publishes it as `DriveBridge-OBD-debug`. The optional `python3 tools/qa/obd-wifi-smoke.py` check uses a connected Android emulator and a fake TCP adapter on the emulator host. Hardware adapter and vehicle compatibility are separate validation steps, including traction-battery readings on Honda e:NS1.

See [verification and test evidence](docs/VERIFICATION.md) and the [DriveDeck OBD analysis in Arabic](docs/DriveDeck-OBD-Analysis.ar.md) for the engineering background.

See [NOTICE.md](NOTICE.md) and [LICENSE](LICENSE) for attribution and licensing.
