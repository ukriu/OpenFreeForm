package com.ukriu.openfreeform;

import android.app.ActivityOptions;
import android.app.TaskInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherApps;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.UserHandle;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.github.libxposed.api.error.HookFailedError;

final class LauncherAppShortcuts {
    static void install(FreeformModule module, ClassLoader loader, LauncherShortcutFactory shortcuts) {
        try {
            Class<?> factory = loader.loadClass("com.android.launcher3.popup.SystemShortcut$Factory");
            Class<?> itemInfo = loader.loadClass("com.android.launcher3.model.data.ItemInfo");
            Method intentGetter = itemInfo.getMethod("getIntent");
            Object ours = Proxy.newProxyInstance(loader, new Class<?>[]{factory}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> "OpenFreeformShortcutFactory";
                    };
                }
                if (!method.getName().equals("getShortcut") || args == null || args.length != 3) return null;
                Object item = args[1];
                Intent intent = (Intent) intentGetter.invoke(item);
                if (intent == null || !Intent.ACTION_MAIN.equals(intent.getAction())
                        || !intent.hasCategory(Intent.CATEGORY_LAUNCHER) || intent.getComponent() == null) return null;
                Context context = (Context) args[0];
                ComponentName component = intent.getComponent();
                UserHandle user = (UserHandle) itemInfo.getField("user").get(item);
                View source = (View) args[2];
                try {
                    return shortcuts.create(context, args[0], item, source,
                            () -> launch(context, component, user));
                } catch (ReflectiveOperationException | android.content.pm.PackageManager.NameNotFoundException
                         | RuntimeException | LinkageError e) {
                    Log.w("OpenFreeform", "Cannot create app menu shortcut", e);
                    return null;
                }
            });
            Class<?> launcher = loader.loadClass("com.android.launcher3.uioverrides.QuickstepLauncher");
            module.hook(launcher.getDeclaredMethod("getSupportedShortcuts", itemInfo)).intercept(chain -> {
                Stream<?> current = (Stream<?>) chain.proceed();
                if (current == null) return Stream.of(ours);
                List<Object> entries;
                try (current) {
                    entries = current.collect(Collectors.toCollection(ArrayList::new));
                }
                if (!entries.contains(ours)) entries.add(Math.min(1, entries.size()), ours);
                return entries.stream();
            });
            Log.i("OpenFreeform", "Installed home screen and drawer shortcuts");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w("OpenFreeform", "App menu shortcut unavailable", e);
        }
    }

    static Rect bounds(Context context) {
        Rect area = new Rect(context.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds());
        area.inset(area.width() / 8, area.height() / 6);
        return area;
    }

    private static void launch(Context context, ComponentName component, UserHandle user) {
        try {
            Class<?> manager = Class.forName("android.app.ActivityTaskManager");
            List<?> tasks = (List<?>) manager.getMethod("getTasks", int.class)
                    .invoke(manager.getMethod("getInstance").invoke(null), 100);
            Method userId = UserHandle.class.getMethod("getIdentifier");
            int requestedUser = (int) userId.invoke(user);
            Rect destination = bounds(context);
            for (Object item : tasks) {
                TaskInfo task = (TaskInfo) item;
                if (TaskInfo.class.getField("userId").getInt(task) == requestedUser
                        && task.baseIntent != null && component.equals(task.baseIntent.getComponent())
                        && RecentsShortcut.moveTask(task.taskId, destination)) return;
            }
            Bundle options = ActivityOptions.makeBasic().setLaunchBounds(destination).toBundle();
            options.putInt("android.activity.windowingMode", 5);
            options.putBoolean("android.activity.alwaysOnTop", true);
            context.getSystemService(LauncherApps.class).startMainActivity(component, user, null, options);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LauncherShortcutFactory.showFailure(context, e);
        }
    }
}
