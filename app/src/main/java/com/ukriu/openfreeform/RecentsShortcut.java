package com.ukriu.openfreeform;

import android.app.TaskInfo;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.error.HookFailedError;

final class RecentsShortcut {
    private static final String TAG = "OpenFreeform";
    private static final String PKG = "com.ukriu.openfreeform";
    private static final String QS = "com.android.quickstep.";

    static void install(FreeformModule module, ClassLoader loader) {
        new OverviewWindows().install(module, loader);
        try {
            Class<?> factoryClass = loader.loadClass(QS + "TaskShortcutFactory");
            Class<?> shortcut = loader.loadClass(factoryClass.getName() + "$FreeformSystemShortcut");
            Class<?> container = loader.loadClass(QS + "views.RecentsViewContainer");
            Class<?> task = loader.loadClass(QS + "views.TaskContainer");
            Class<?> taskView = loader.loadClass(QS + "views.TaskView");
            Class<?> system = loader.loadClass("com.android.launcher3.popup.SystemShortcut");
            module.hook(system.getDeclaredMethod("setIconAndLabelFor", View.class, TextView.class))
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        if (!shortcut.isInstance(chain.getThisObject())) return result;
                        View icon = (View) chain.getArg(0);
                        TextView label = (TextView) chain.getArg(1);
                        label.setText("OpenFreeForm");
                        try {
                            Resources r = icon.getContext().getPackageManager().getResourcesForApplication(PKG);
                            int id = r.getIdentifier("select_window_2", "drawable", PKG);
                            Drawable glyph = r.getDrawable(id, null).mutate();
                            glyph.setTintList(label.getTextColors());
                            icon.setBackground(glyph);
                        } catch (Exception e) {
                            Log.w(TAG, "Using Launcher3 fallback icon", e);
                        }
                        return result;
                    });
            Field taskContainer = shortcut.getDeclaredField("mTaskContainer");
            taskContainer.setAccessible(true);
            Method taskGetter = task.getMethod("getTask");
            Field taskCard = shortcut.getDeclaredField("mTaskView");
            taskCard.setAccessible(true);
            module.hook(shortcut.getDeclaredMethod("startActivity")).intercept(chain -> {
                try {
                    Object owner = chain.getThisObject();
                    Object item = taskGetter.invoke(taskContainer.get(owner));
                    Object key = item.getClass().getField("key").get(item);
                    int id = key.getClass().getField("id").getInt(key);
                    View card = (View) taskCard.get(owner);
                    Rect bounds = new Rect(0, 0, card.getResources().getDisplayMetrics().widthPixels,
                            card.getResources().getDisplayMetrics().heightPixels);
                    bounds.inset(bounds.width() / 8, bounds.height() / 6);
                    if (moveTask(id, bounds)) return null;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    Log.w(TAG, "Falling back to Quickstep launch", e);
                }
                return chain.proceed();
            });
            Class<?> event = loader.loadClass("com.android.launcher3.logging.StatsLogManager$LauncherEvent");
            Object tap = event.getField("LAUNCHER_SYSTEM_SHORTCUT_FREE_FORM_TAP").get(null);
            Constructor<?> create = shortcut.getDeclaredConstructor(int.class, int.class, container, task, event);
            create.setAccessible(true);
            int iconId = loader.loadClass("com.android.launcher3.R$drawable")
                    .getField("ic_caption_desktop_button_foreground").getInt(null);
            int labelId = loader.loadClass("com.android.launcher3.R$string")
                    .getField("recent_task_option_freeform").getInt(null);
            Method first = taskView.getMethod("getFirstTaskContainer");
            Method from = container.getMethod("containerFromContext", Context.class);

            Class<?> overlay = loader.loadClass(QS + "TaskOverlayFactory");
            module.hook(overlay.getDeclaredMethod("getEnabledShortcuts", taskView, task))
                    .intercept(chain -> {
                        List<?> current = (List<?>) chain.proceed();
                        View view = (View) chain.getArg(0);
                        if (view.getClass() != taskView) return current;
                        for (Object item : current) if (shortcut.isInstance(item)) return current;
                        try {
                            Object host = from.invoke(null, view.getContext());
                            Object selected = chain.getArg(1);
                            if (selected == null) selected = first.invoke(view);
                            if (selected == null) return current;
                            Object item = taskGetter.invoke(selected);
                            if (!item.getClass().getField("isDockable").getBoolean(item)) return current;
                            Object extra = create.newInstance(iconId, labelId, host, selected, tap);
                            List<Object> merged = new ArrayList<>(current);
                            merged.add(Math.min(1, merged.size()), extra);
                            return merged;
                        } catch (ReflectiveOperationException | RuntimeException e) {
                            Log.w(TAG, "Cannot add Recents shortcut", e);
                            return current;
                        }
                    });
            Log.i(TAG, "Installed Launcher3 shortcut");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Launcher3 shortcut unavailable", e);
        }
    }

    // A plain startActivityFromRecents may send an empty TO_FRONT transition
    // for the foreground card. Explicitly collect the task in a CHANGE instead.
    private static boolean moveTask(int id, Rect bounds) throws ReflectiveOperationException {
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
