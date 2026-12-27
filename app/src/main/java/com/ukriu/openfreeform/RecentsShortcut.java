package com.ukriu.openfreeform;

import android.app.TaskInfo;
import android.content.Context;
import android.graphics.Rect;
import android.util.Log;
import android.view.View;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.error.HookFailedError;

final class RecentsShortcut {
    private static final String QS = "com.android.quickstep.";

    static void install(FreeformModule module, ClassLoader loader) {
        new OverviewWindows().install(module, loader);
        LauncherShortcutFactory shortcuts = new LauncherShortcutFactory(loader);
        LauncherAppShortcuts.install(module, loader, shortcuts);
        try {
            Class<?> container = loader.loadClass(QS + "views.RecentsViewContainer");
            Class<?> task = loader.loadClass(QS + "views.TaskContainer");
            Class<?> taskView = loader.loadClass(QS + "views.TaskView");
            Class<?> recentsView = loader.loadClass(QS + "views.RecentsView");
            Method first = taskView.getMethod("getFirstTaskContainer");
            Method from = container.getMethod("containerFromContext", Context.class);
            Method taskGetter = task.getMethod("getTask");
            Method itemGetter = task.getMethod("getItemInfo");
            Method panelGetter = container.getMethod("getOverviewPanel");
            Method home = container.getMethod("returnToHomescreenAfterFreeformShortcut");
            Method finish = recentsView.getMethod("finishRecentsAnimation", boolean.class, boolean.class, Runnable.class);
            Class<?> overlay = loader.loadClass(QS + "TaskOverlayFactory");
            module.hook(overlay.getDeclaredMethod("getEnabledShortcuts", taskView, task)).intercept(chain -> {
                List<?> current = (List<?>) chain.proceed();
                View card = (View) chain.getArg(0);
                if (card.getClass() != taskView) return current;
                for (Object entry : current) if (shortcuts.isOurShortcut(entry)) return current;
                try {
                    Object selected = chain.getArg(1);
                    if (selected == null) selected = first.invoke(card);
                    if (selected == null) return current;
                    Object recent = taskGetter.invoke(selected);
                    if (!recent.getClass().getField("isDockable").getBoolean(recent)) return current;
                    Object key = recent.getClass().getField("key").get(recent);
                    int id = key.getClass().getField("id").getInt(key);
                    Object host = from.invoke(null, card.getContext());
                    Runnable open = () -> {
                        try {
                            View panel = (View) panelGetter.invoke(host);
                            Runnable launch = () -> {
                                try {
                                    home.invoke(host);
                                    panel.post(() -> {
                                        try {
                                            if (!moveTask(id, LauncherAppShortcuts.bounds(card.getContext()))) {
                                                throw new IllegalStateException("Task no longer exists");
                                            }
                                        } catch (ReflectiveOperationException | RuntimeException e) {
                                            LauncherShortcutFactory.showFailure(card.getContext(), e);
                                        }
                                    });
                                } catch (ReflectiveOperationException | RuntimeException e) {
                                    LauncherShortcutFactory.showFailure(card.getContext(), e);
                                }
                            };
                            finish.invoke(panel, true, false, launch);
                        } catch (ReflectiveOperationException | RuntimeException e) {
                            LauncherShortcutFactory.showFailure(card.getContext(), e);
                        }
                    };
                    Object entry = shortcuts.create(card.getContext(), host, itemGetter.invoke(selected), card, open);
                    List<Object> merged = new ArrayList<>(current);
                    merged.add(Math.min(1, merged.size()), entry);
                    return merged;
                } catch (ReflectiveOperationException | android.content.pm.PackageManager.NameNotFoundException
                         | RuntimeException | LinkageError e) {
                    Log.w("OpenFreeform", "Cannot add independent Recents shortcut", e);
                    return current;
                }
            });
            Log.i("OpenFreeform", "Installed independent Recents shortcut");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w("OpenFreeform", "Recents shortcut unavailable", e);
        }
    }

    // A plain startActivityFromRecents may send an empty TO_FRONT transition
    // for the foreground card. Explicitly collect the task in a CHANGE instead.
    static boolean moveTask(int id, Rect bounds) throws ReflectiveOperationException {
        Class<?> manager = Class.forName("android.app.ActivityTaskManager");
        Object instance = manager.getMethod("getInstance").invoke(null);
        List<?> tasks = (List<?>) manager.getMethod("getTasks", int.class).invoke(instance, 100);
        Class<?> type = Class.forName("android.window.WindowContainerTransaction");
        Class<?> tokenType = Class.forName("android.window.WindowContainerToken");
        Class<?> organizer = Class.forName("android.window.WindowOrganizer");
        Object tx = type.getConstructor().newInstance();
        for (Object value : tasks) {
            TaskInfo task = (TaskInfo) value;
            if (task.taskId != id) continue;
            Object token = TaskInfo.class.getField("token").get(task);
            type.getMethod("setWindowingMode", tokenType, int.class).invoke(tx, token, 5);
            type.getMethod("setBounds", tokenType, Rect.class).invoke(tx, token, bounds);
            type.getMethod("setAlwaysOnTop", tokenType, boolean.class).invoke(tx, token, true);
            type.getMethod("reorder", tokenType, boolean.class).invoke(tx, token, true);
            organizer.getMethod("startNewTransition", int.class, type)
                    .invoke(organizer.getConstructor().newInstance(), 6, tx);
            return true;
        }
        return false;
    }
}
