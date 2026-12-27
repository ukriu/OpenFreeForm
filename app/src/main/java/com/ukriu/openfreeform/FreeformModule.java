package com.ukriu.openfreeform;

import android.content.pm.PackageManager;
import android.util.Log;
import android.app.ActivityManager;
import android.app.ActivityOptions;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.error.HookFailedError;

public final class FreeformModule extends XposedModule {
    private static final String TAG = "OpenFreeform";

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        ResizeHooks.installFramework(this, param.getClassLoader());
        DisplayHooks.installFramework(this, param.getClassLoader());
        try {
            // The one-argument check in ATMS delegates to this overload with version zero.
            Class<?> pm = Class.forName("android.app.ApplicationPackageManager",
                    false, param.getClassLoader());
            hook(pm.getDeclaredMethod("hasSystemFeature", String.class, int.class)).intercept(chain -> {
                if (PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT.equals(chain.getArg(0))
                        && Integer.valueOf(0).equals(chain.getArg(1))) {
                    return true;
                }
                return chain.proceed();
            });
            Log.i(TAG, "Installed freeform feature hook in system_server");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError
                 | HookFailedError failure) {
            Log.e(TAG, "Cannot install freeform feature hook on this ROM", failure);
        }
        try {
            installTaskLayering(param.getClassLoader());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError
                 | HookFailedError failure) {
            Log.w(TAG, "Task layering unavailable", failure);
        }
    }

    private static final int FREEFORM = 5;

    // The launch result is the root task. Only change successful picker launches
    // that actually ended up in freeform, after Android validates the options.
    private void installTaskLayering(ClassLoader loader) throws ReflectiveOperationException {
        String wm = "com.android.server.wm.";
        Class<?> starter = loader.loadClass(wm + "ActivityStarter");
        Class<?> record = loader.loadClass(wm + "ActivityRecord");
        Class<?> task = loader.loadClass(wm + "Task");
        Field caller = record.getDeclaredField("launchedFromPackage");
        caller.setAccessible(true);
        Method mode = loader.loadClass(wm + "ConfigurationContainer")
                .getDeclaredMethod("getWindowingMode");
        Method pin = task.getDeclaredMethod("setAlwaysOnTop", boolean.class);
        mode.setAccessible(true);
        pin.setAccessible(true);
        for (Method method : starter.getDeclaredMethods()) {
            Class<?>[] args = method.getParameterTypes();
            if (!method.getName().equals("handleStartResult") || method.getReturnType() != task
                    || args.length < 2 || args[0] != record || args[1] != ActivityOptions.class) {
                continue;
            }
            hook(method).intercept(chain -> {
                Object root = chain.proceed();
                try {
                    if (root != null && chain.getArg(1) != null
                            && "com.ukriu.openfreeform".equals(caller.get(chain.getArg(0)))
                            && Integer.valueOf(FREEFORM).equals(mode.invoke(root))) {
                        pin.invoke(root, true);
                        Log.i(TAG, "Freeform task set always on top");
                    }
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    Log.w(TAG, "Cannot change task layering", failure);
                }
                return root;
            });
            Log.i(TAG, "Installed task layering hook");
            return;
        }
        throw new NoSuchMethodException("ActivityStarter.handleStartResult");
    }

    @Override
    @android.annotation.SuppressLint("BlockedPrivateApi") // Runs inside SystemUI under LSPosed.
    public void onPackageReady(PackageReadyParam param) {
        if ("com.android.launcher3".equals(param.getPackageName())) {
            RecentsShortcut.install(this, param.getClassLoader());
            return;
        }
        if (!"com.android.systemui".equals(param.getPackageName())) return;
        ResizeHooks.installShell(this, param.getClassLoader());
        DisplayHooks.installCaption(this, param.getClassLoader());
        WindowControls windows = new WindowControls();
        windows.install(this, param.getClassLoader());
        new RecentsWindows(windows).install(this, param.getClassLoader());
        // The caption listener checks this on both pointer movement and release.
        // A rejected drop restores the original surface position without a resize.
        try {
            Class<?> state = param.getClassLoader().loadClass(
                    "com.android.wm.shell.desktopmode.ShellDesktopStateImpl");
            Method eligible = state.getDeclaredMethod("isEligibleWindowDropTarget", int.class);
            if (eligible.getReturnType() == boolean.class) {
                hook(eligible).intercept(chain -> {
                    if (Integer.valueOf(0).equals(chain.getArg(0))) return true;
                    return chain.proceed();
                });
                Log.i(TAG, "Installed default display window drop hook");
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError
                 | HookFailedError failure) {
            Log.w(TAG, "Window drop hook unavailable", failure);
        }

        try {
            ClassLoader loader = param.getClassLoader();
            Class<?> helper = loader.loadClass(
                    "com.android.wm.shell.windowdecor.common.CaptionVisibilityHelper");
            Class<?> info = loader.loadClass("android.app.TaskInfo");
            Method mode = info.getDeclaredMethod("getWindowingMode");
            Field display = info.getDeclaredField("displayId");
            mode.setAccessible(true);
            display.setAccessible(true);
            Method caption = helper.getDeclaredMethod("shouldCreateCaption",
                    ActivityManager.RunningTaskInfo.class, boolean.class);
            hook(caption).intercept(chain -> {
                Object original = chain.proceed();
                if (Boolean.TRUE.equals(original)) return original;
                Object task = chain.getArg(0);
                try {
                    // Keep desktop policy unchanged for fullscreen and external displays.
                    if (display.getInt(task) == 0 && Integer.valueOf(FREEFORM).equals(mode.invoke(task))) {
                        return true;
                    }
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    Log.w(TAG, "Cannot read caption task", failure);
                }
                return original;
            });
            Log.i(TAG, "Installed SystemUI caption hook");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError
                 | HookFailedError failure) {
            Log.w(TAG, "SystemUI caption hook unavailable", failure);
        }
    }
}
