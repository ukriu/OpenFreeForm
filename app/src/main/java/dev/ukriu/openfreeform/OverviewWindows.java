package dev.ukriu.openfreeform;

import android.content.Intent;
import android.util.Log;
import android.view.View;
import java.lang.reflect.Field;
import io.github.libxposed.api.error.HookFailedError;

final class OverviewWindows {
    void install(FreeformModule module, ClassLoader loader) {
        try {
            Class<?> recents = loader.loadClass("com.android.quickstep.views.RecentsView");
            module.hook(recents.getDeclaredMethod("setOverviewStateEnabled", boolean.class)).intercept(chain -> {
                Object result = chain.proceed();
                View panel = (View) chain.getThisObject();
                send(panel.getContext(), (boolean) chain.getArg(0) && panel.getWindowVisibility() == View.VISIBLE);
                return result;
            });
            module.hook(recents.getDeclaredMethod("onWindowVisibilityChanged", int.class)).intercept(chain -> {
                Object result = chain.proceed();
                if ((int) chain.getArg(0) != View.VISIBLE) send(((View) chain.getThisObject()).getContext(), false);
                return result;
            });
            Class<?> launcher = loader.loadClass("com.android.launcher3.Launcher");
            Class<?> state = loader.loadClass("com.android.launcher3.LauncherState");
            Object overview = state.getField("OVERVIEW").get(null);
            module.hook(launcher.getDeclaredMethod("onStateSetStart", state)).intercept(chain -> {
                if (chain.getArg(0) == overview) {
                    Object panel = launcher.getMethod("getOverviewPanel").invoke(chain.getThisObject());
                    capture(panel, loader);
                    send((android.content.Context) chain.getThisObject(), true);
                }
                return chain.proceed();
            });
            module.hook(launcher.getDeclaredMethod("onStateSetEnd", state)).intercept(chain -> {
                Object result = chain.proceed();
                send((android.content.Context) chain.getThisObject(), chain.getArg(0) == overview);
                if (chain.getArg(0) == overview) {
                    Object panel = launcher.getMethod("getOverviewPanel").invoke(chain.getThisObject());
                    ((View) panel).post(() -> {
                        try {
                            loader.loadClass("com.android.quickstep.views.RecentsView")
                                    .getMethod("switchToScreenshot", Runnable.class)
                                    .invoke(panel, (Runnable) () -> {});
                        } catch (ReflectiveOperationException e) {
                            Log.w("OpenFreeform", "Cannot settle Overview thumbnails", e);
                        }
                    });
                }
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w("OpenFreeform", "Overview visibility unavailable", e);
        }
    }

    private void capture(Object panel, ClassLoader loader) {
        try {
            Class<?> manager = Class.forName("android.app.ActivityTaskManager");
            java.util.List<?> tasks = (java.util.List<?>) manager.getMethod("getTasks", int.class)
                    .invoke(manager.getMethod("getInstance").invoke(null), 100);
            Class<?> wrapper = loader.loadClass("com.android.systemui.shared.system.ActivityManagerWrapper");
            Object instance = wrapper.getMethod("getInstance").invoke(null);
            java.lang.reflect.Method take = wrapper.getMethod("takeTaskThumbnail", int.class);
            java.util.HashMap<Integer,Object> snapshots = new java.util.HashMap<>();
            for (Object task : tasks) {
                if (!(boolean) android.app.TaskInfo.class.getMethod("isFreeform").invoke(task)) continue;
                int id = ((android.app.TaskInfo) task).taskId;
                Object thumbnail = take.invoke(instance, id);
                if (thumbnail != null) snapshots.put(id, thumbnail);
            }
            java.lang.reflect.Method screenshot = loader.loadClass("com.android.quickstep.views.RecentsView")
                    .getMethod("switchToScreenshot", java.util.HashMap.class, Runnable.class);
            screenshot.invoke(panel, snapshots, (Runnable) () -> {});
            ((View) panel).post(() -> {
                try { screenshot.invoke(panel, snapshots, (Runnable) () -> {}); }
                catch (ReflectiveOperationException e) { Log.w("OpenFreeform", "Cannot refresh Overview snapshots", e); }
            });
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("OpenFreeform", "Cannot capture floating windows", e);
        }
    }

    private void send(android.content.Context context, boolean visible) {
        context.sendBroadcast(new Intent("dev.ukriu.openfreeform.OVERVIEW")
                .setPackage("com.android.systemui").putExtra("visible", visible));
    }
}
