package dev.ukriu.openfreeform;

import android.app.TaskInfo;
import android.util.Log;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;

import io.github.libxposed.api.error.HookFailedError;

final class OverviewWindows {
    private final LinkedHashMap<Integer,Object> lowered = new LinkedHashMap<>();
    private static final String TAG = "OpenFreeform";

    void install(FreeformModule module, ClassLoader loader) {
        if (android.os.Build.VERSION.SDK_INT < 32) return;
        try {
            Class<?> launcher = loader.loadClass("com.android.launcher3.Launcher");
            Class<?> state = loader.loadClass("com.android.launcher3.LauncherState");
            Object overviewState = state.getField("OVERVIEW").get(null);
            module.hook(launcher.getDeclaredMethod("onStateSetStart", state)).intercept(chain -> {
                if (chain.getArg(0) == overviewState) {
                    Object panel = launcher.getMethod("getOverviewPanel").invoke(chain.getThisObject());
                    capture(panel, loader);
                    update(true);
                }
                return chain.proceed();
            });
            Class<?> recents = loader.loadClass("com.android.quickstep.views.RecentsView");
            Field overview = recents.getDeclaredField("mOverviewStateEnabled");
            overview.setAccessible(true);
            module.hook(recents.getDeclaredMethod("setOverviewStateEnabled", boolean.class))
                    .intercept(chain -> {
                        View view = (View) chain.getThisObject();
                        boolean entering = (boolean) chain.getArg(0);
                        if (entering && view.getWindowVisibility() == View.VISIBLE) update(true);
                        Object result = chain.proceed();
                        if (!entering) view.post(() -> update(false));
                        return result;
                    });
            module.hook(recents.getDeclaredMethod("onWindowVisibilityChanged", int.class))
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        update((int) chain.getArg(0) == View.VISIBLE && overview.getBoolean(chain.getThisObject()));
                        return result;
                    });
            module.hook(recents.getDeclaredMethod("onDetachedFromWindow")).intercept(chain -> {
                update(false);
                return chain.proceed();
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Overview integration unavailable", e);
        }
    }

    private void capture(Object panel, ClassLoader loader) {
        if (android.os.Build.VERSION.SDK_INT < 32) return;
        try {
            Class<?> manager = Class.forName("android.app.ActivityTaskManager");
            List<?> tasks = (List<?>) manager.getMethod("getTasks", int.class)
                    .invoke(manager.getMethod("getInstance").invoke(null), 100);
            Class<?> wrapper = loader.loadClass("com.android.systemui.shared.system.ActivityManagerWrapper");
            Object instance = wrapper.getMethod("getInstance").invoke(null);
            Method take = wrapper.getMethod("takeTaskThumbnail", int.class);
            java.util.HashMap<Integer,Object> snapshots = new java.util.HashMap<>();
            for (Object value : tasks) {
                TaskInfo task = (TaskInfo) value;
                if (task.isVisible() && (boolean) TaskInfo.class.getMethod("isFreeform").invoke(task)) {
                    Object thumbnail = take.invoke(instance, task.taskId);
                    if (thumbnail != null) snapshots.put(task.taskId, thumbnail);
                }
            }
            if (!snapshots.isEmpty()) {
                Method screenshot = loader.loadClass("com.android.quickstep.views.RecentsView")
                        .getMethod("switchToScreenshot", java.util.HashMap.class, Runnable.class);
                screenshot.invoke(panel, snapshots, (Runnable) () -> {});
                ((View) panel).post(() -> {
                    try { screenshot.invoke(panel, snapshots, (Runnable) () -> {}); }
                    catch (ReflectiveOperationException e) { Log.w(TAG, "Cannot refresh Overview", e); }
                });
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Cannot capture floating task for Overview", e);
        }
    }

    private void update(boolean entering) {
        if (android.os.Build.VERSION.SDK_INT < 32) return;
        if (entering != lowered.isEmpty()) return;
        try {
            Class<?> manager = Class.forName("android.app.ActivityTaskManager");
            List<?> tasks = (List<?>) manager.getMethod("getTasks", int.class)
                    .invoke(manager.getMethod("getInstance").invoke(null), 100);
            Class<?> type = Class.forName("android.window.WindowContainerTransaction");
            Class<?> token = Class.forName("android.window.WindowContainerToken");
            Class<?> organizer = Class.forName("android.window.WindowOrganizer");
            Object tx = type.getConstructor().newInstance();
            Method pin = type.getMethod("setAlwaysOnTop", token, boolean.class);
            Method reorder = type.getMethod("reorder", token, boolean.class);
            LinkedHashMap<Integer,Object> pending = new LinkedHashMap<>();
            // getTasks is front-to-back. Restore the frontmost task last.
            for (int i = tasks.size() - 1; i >= 0; i--) {
                TaskInfo task = (TaskInfo) tasks.get(i);
                Object handle = TaskInfo.class.getField("token").get(task);
                if (!entering && !handle.equals(lowered.get(task.taskId))) continue;
                if (!(boolean) TaskInfo.class.getMethod("isFreeform").invoke(task)
                        || TaskInfo.class.getField("displayId").getInt(task) != 0) continue;
                if (entering) {
                    Object config = TaskInfo.class.getField("configuration").get(task);
                    Object window = config.getClass().getField("windowConfiguration").get(config);
                    if (!(boolean) window.getClass().getMethod("isAlwaysOnTop").invoke(window)
                            || !task.isVisible()) continue;
                }
                pin.invoke(tx, handle, !entering);
                reorder.invoke(tx, handle, !entering);
                pending.put(task.taskId, handle);
            }
            if (!pending.isEmpty()) organizer.getMethod("applyTransaction", type)
                    .invoke(organizer.getConstructor().newInstance(), tx);
            if (entering) lowered.putAll(pending);
            else lowered.clear();
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Cannot update floating windows for Overview", e);
        }
    }
}
