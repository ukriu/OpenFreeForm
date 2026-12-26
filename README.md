# OpenFreeform

An experimental LSPosed API 101 module and searchable floating-window launcher for AOSP-based ROMs. The minimum Android version is 11. Device compatibility is unverified.

## Build

Use JDK 17, Gradle 8.11.1 and the Android SDK with platform 36 and build tools 35.0.0. Set ANDROID_HOME to the SDK location or set sdk.dir in local.properties. From the project root run

```sh
gradle :app:assembleDebug :app:lintDebug
```

Install `app/build/outputs/apk/debug/app-debug.apk`. The GitHub Actions workflow also builds this APK, checks the three LSPosed metadata files in the archive and uploads the debug artifact. CI debug signing keys can change between builds.

## Use and verify

1. Install the APK on a test device with an LSPosed build supporting modern API 101. Enable OpenFreeform and verify **System Framework** (scope identifier `system`) is selected.
2. Reboot. Check for the hook installation message with `adb logcat -b all -d -s OpenFreeform:I`.
3. Open OpenFreeform, search by label or package, then tap a resizable app that is not already running. Try moving and resizing the window. Launch a second app and check both remain usable.
4. To inspect Android's task state, run `adb shell dumpsys activity activities` and look for the target task with `mode=freeform`. The log message alone only confirms hook installation.
5. To undo the hook, disable the module and reboot. No global settings are written.

## Behavior and limitations

The [API 101 system-server callback](https://github.com/libxposed/api/blob/101.0.1/api/src/main/java/io/github/libxposed/api/XposedModuleInterface.java) installs a hook on [ApplicationPackageManager](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/app/ApplicationPackageManager.java). It returns true for the version-zero freeform feature check throughout system_server, including [ActivityTaskManagerService.retrieveSettings](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/services/core/java/com/android/server/wm/ActivityTaskManagerService.java). Other processes may still see the original feature value.

The picker requests centered bounds and freeform mode 5 using the internal [AOSP ActivityOptions bundle key](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-tv-material-release/android-34/android/app/ActivityOptions.java). A ROM may change these internals, reuse an existing fullscreen task or ignore the request. Try dismissing the task from Recents first. The module leaves app resize restrictions intact and relies on the ROM for multi-window support, captions, dragging and resizing. It does not add a Recents menu item.
