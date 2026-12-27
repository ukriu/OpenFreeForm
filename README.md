# OpenFreeform

An experimental LSPosed API 101 module and searchable floating-window launcher for AOSP-based ROMs. The minimum Android version is 11. The window controls and Recents integration target LineageOS 24 (API 37).

## App picker

Choose a starting size, then tap an icon in the grid. Search matches both app names and package IDs. Drag down the letter strip to jump between sections. Accented Latin names are grouped with their base letter and other initials appear under #.

The palette button switches between the default thistle theme and Material dynamic colors on supported Android 12+ devices. Both follow the system light or dark setting.

## Resizing

On supported ROMs, the SystemUI hook handles freeform edge drags and the framework hook skips minimum task dimensions for nonempty freeform bounds. Reboot after updating to load both hooks. The initial size presets do not constrain subsequent resizing. The window must retain positive area and resizing stays inside the available display. Apps may clip content or hide controls when shrunk below their intended size.

## Build

Use JDK 17, Gradle 8.11.1 and the Android SDK with platform 36 and build tools 35.0.0. Set ANDROID_HOME to the SDK location or set sdk.dir in local.properties. From the project root run

```sh
gradle :app:assembleDebug :app:lintDebug
```

Install `app/build/outputs/apk/debug/app-debug.apk`. The GitHub Actions workflow also builds this APK, checks the three LSPosed metadata files in the archive and uploads the debug artifact. CI debug signing keys can change between builds.

## Use and verify

1. Install the APK on a test device with an LSPosed build supporting modern API 101. Enable OpenFreeform and select **System Framework** (`system`), **System UI** (`com.android.systemui`) and **Launcher3 / Trebuchet** (`com.android.launcher3`). Recheck these scopes after reinstalling.
2. Reboot. Check for the hook installation message with `adb logcat -b all -d -s OpenFreeform:I`.
3. Open OpenFreeform, choose Compact, Medium or Large, search by label or package, then tap a resizable app that is not already running. Try moving and resizing the window. Switch to another fullscreen app and check that the floating window remains visible and interactive. Close it via its caption when finished.
4. To inspect Android's task state, run `adb shell dumpsys activity activities` and look for the target task with `mode=freeform`. The log message alone only confirms hook installation.
5. To undo the hook, disable the module and reboot. No global settings are written.

## Behavior and limitations

The [API 101 system-server callback](https://github.com/libxposed/api/blob/101.0.1/api/src/main/java/io/github/libxposed/api/XposedModuleInterface.java) installs a hook on [ApplicationPackageManager](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/app/ApplicationPackageManager.java). It returns true for the version-zero freeform feature check throughout system_server, including [ActivityTaskManagerService.retrieveSettings](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/services/core/java/com/android/server/wm/ActivityTaskManagerService.java). Other processes may still see the original feature value.

The picker requests centered bounds and freeform mode 5 using the internal [AOSP ActivityOptions bundle key](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-tv-material-release/android-34/android/app/ActivityOptions.java). A ROM may change these internals, reuse an existing fullscreen task or ignore the request. Try dismissing the task from Recents first. Apps still need to support entering freeform mode. The module relies on the ROM for native window decorations and task management.

## LineageOS 24 window controls

Version 0.2.1 targets the API 37 framework and SystemUI method signatures observed on LineageOS 24. SystemUI's `CaptionVisibilityHelper.shouldCreateCaption` can reject freeform tasks on the built-in phone display. The module requests native captions for all freeform tasks on display 0, leaving fullscreen and external-display caption decisions alone. It does not turn on desktop mode globally.

In system_server, the module asks the freeform root task returned by `ActivityStarter.handleStartResult` to stay on top for launches from OpenFreeform. This is task ordering, not an overlay permission. ROMs that lack either hook can still use the size presets. Check the OpenFreeform log tag for hook availability and task-layering messages.

On LineageOS 24, the caption listener also checks `ShellDesktopStateImpl.isEligibleWindowDropTarget` before committing a move. OpenFreeform allows window drops on display 0 even without an active desktop. External display decisions still come from SystemUI.

For ADB updates signed with the same key, use `adb install --no-incremental -r path/to/app.apk`. With an incremental install, the APK may be unavailable to LSPosed during early system_server startup. After reboot, check for both the task layering and SystemUI hook messages.

## Window controls on LineageOS 24

Drag the title bar to the top-left or top-right corner and release to minimize. The window shrinks into the edge over 300 ms. The square button returns the same task to ordinary fullscreen mode and clears always-on-top. The minus button picks the nearer edge, defaulting to the right for centered windows. A small rectangle marks the active minimize corner during a drag. Tap the exposed half of the preview to restore the window at its previous size with its title bar near your tap. The X button releases the selected window’s always-on-top state and returns to Home, preserving its task in Recents and allowing the app’s normal Home behavior.

The previews scale the existing task surface. They do not capture screenshots, suspend the app or change its layout. SystemUI places a tap target over the visible part. Previews stack along each edge while space permits. Configuration changes such as rotation restore the windows. These controls target default-display freeform tasks and depend on the ROM's WM Shell implementation.

## Recents and icon

In Launcher3 Recents, open the menu above an individual resizable task and select **OpenFreeForm**. The module inserts its own shortcut after App info. The same action is available when holding an app icon on the home screen or in the app drawer. It launches the app for the selected Android user or moves its existing task into a floating window. Launcher3 supplies any stock Freeform action separately. Third-party launchers and grouped cards are outside the scope of this integration.

The icon uses [Google Material Symbols Outlined, select_window_2](https://fonts.google.com/icons?selected=Material+Symbols+Outlined:select_window_2), converted from the Google Fonts glyph into Android vector drawables. See [Apache 2.0 license](MATERIAL-SYMBOLS-LICENSE). The adaptive icon uses a thistle foreground on dark plum, with a monochrome layer for Android 13+ launchers that support themed icons.

## Rotation and immersive apps

On LineageOS 24, OpenFreeform fits freeform windows to the stable display bounds with a uniform scale factor. Android retains the requested bounds so rotating back restores the previous size and position unless you resize or move the task. The app can still adapt its internal layout to the available space.

The caption uses a separate density based on display height, ranging from 60% to 80% of normal density. This scales the title, buttons and hit areas together. A fullscreen app can request immersive status and navigation bars while a freeform task is on top. System gestures and explicit system bar policies still apply.

## Recents gestures

SystemUI temporarily suspends freeform task stacking in the Recents start transaction. Launcher3 supplies task thumbnails before the floating surfaces are hidden, then signals when Overview closes. The module restores the surfaces and task stacking after the transition completes. This handles both the gesture animation and Launcher3's direct Overview path from Home.


## Version 1.0.0

The Android package is `com.ukriu.openfreeform`. Enable this module in LSPosed with System Framework, System UI and Launcher3 scope, then reboot when migrating from the earlier package.

The minimize target preserves the dragged window's aspect ratio and fits inside a 128 dp box, with smaller limits on compact displays. Its fill and outline follow Android's wallpaper palette. Starting-size presets appear at the bottom of the picker under Initial Window Size.

The launcher shortcut extends Launcher3’s SystemShortcut through a separate class loader. The launcher-stubs library supplies compile-time signatures through a compileOnly dependency. Its classes are excluded from the APK.

Minimized previews retain their scale, position and stacking when leaving Recents, so they stay minimized until tapped.
