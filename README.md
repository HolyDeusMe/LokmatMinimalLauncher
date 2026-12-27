# Minimal Watch Home

An independent Android launcher prototype for the Lokmat APPLLP Max watch (640×480 landscape).
It is not affiliated with Lokmat.

## Features

- Minimal black dashboard with clock, date, daily steps, latest heart-rate reading, and battery level.
- Charging bolt/status and a low-battery warning at 15% or below.
- Fixed Telegram and camera shortcuts plus up to five user-selected apps (seven shortcuts total).
- Swipe up to open the installed-app grid.
- Add shortcuts with `+`; tap `−`, then tap a custom shortcut twice to remove it.
- Custom shortcuts persist across launcher restarts.
- Leaves the vendor app `com.hebs.mywatch3` installed and unchanged.

The launcher reads steps and the latest pulse value from settings published by the watch's built-in apps (`Settings.Secure`: `watchStep` and `watcherLastHart`). These are vendor-specific and may not be available on other firmware. The launcher refreshes the values while open; Android sensors are fallbacks where available.

## Build

Requirements: JDK 17 and Android SDK. Open the project in Android Studio or build from PowerShell:

```powershell
.\gradlew.bat assembleDebug
```

The debug APK is written to `app\build\outputs\apk\debug\app-debug.apk` and is intentionally not committed.

## Install without changing the default launcher

```powershell
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.deusme.lokmatlauncher/.MainActivity
```

The app does not set itself as the default HOME app. To use it as HOME, select **Minimal Watch Home** under Android Settings → Apps → Default apps → Home app. You can switch back to the original Lokmat home app (`mywatch3`) there.

## License

MIT. See [LICENSE](LICENSE).
