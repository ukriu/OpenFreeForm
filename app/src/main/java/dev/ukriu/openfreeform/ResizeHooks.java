package dev.ukriu.openfreeform;

import android.app.TaskInfo;
import android.content.res.Configuration;
import android.graphics.PointF;
import android.graphics.Rect;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.error.HookFailedError;

final class ResizeHooks {
    private static final String TAG = "OpenFreeform";
    private static final String WM = "com.android.server.wm.";
    private static final String SHELL = "com.android.wm.shell.";

    static void installFramework(FreeformModule module, ClassLoader loader) {
        try {
            Method mode = loader.loadClass(WM + "ConfigurationContainer").getDeclaredMethod("getWindowingMode");
            mode.setAccessible(true);
            Method enforce = loader.loadClass(WM + "Task").getDeclaredMethod(
                    "adjustForMinimalTaskDimensions", Rect.class, Rect.class, Configuration.class);
            module.hook(enforce).intercept(chain -> {
                Rect requested = (Rect) chain.getArg(0);
                if (requested != null && !requested.isEmpty()
                        && Integer.valueOf(5).equals(mode.invoke(chain.getThisObject()))) {
                    return null;
                }
                return chain.proceed();
            });
            Log.i(TAG, "Installed freeform task size hook");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Task size hook unavailable", e);
        }
    }

    @android.annotation.SuppressLint("BlockedPrivateApi") // TaskInfo is inspected in SystemUI only.
    static void installShell(FreeformModule module, ClassLoader loader) {
        try {
            String utility = SHELL + "windowdecor.DragPositioningCallbackUtility";
            Class<?> wrapper = loader.loadClass(SHELL + "windowdecor.WindowDecorationWrapper");
            Class<?> result = loader.loadClass(utility + "$ChangeBoundsResult");
            Method change = loader.loadClass(utility).getDeclaredMethod("changeBounds",
                    int.class, Rect.class, Rect.class, Rect.class, PointF.class,
                    loader.loadClass(SHELL + "common.DisplayController"), wrapper, boolean.class, result);
            Field changed = result.getDeclaredField("boundsChanged");
            changed.setAccessible(true);
            Method info = wrapper.getMethod("getTaskInfo");
            Method mode = TaskInfo.class.getDeclaredMethod("getWindowingMode");
            mode.setAccessible(true);
            module.hook(change).intercept(chain -> {
                int edges = (int) chain.getArg(0);
                if (edges == 0 || (edges & ~15) != 0
                        || !Integer.valueOf(5).equals(mode.invoke(info.invoke(chain.getArg(6))))) {
                    return chain.proceed();
                }
                Rect out = (Rect) chain.getArg(1);
                Rect start = (Rect) chain.getArg(2);
                Rect display = (Rect) chain.getArg(3);
                PointF delta = (PointF) chain.getArg(4);
                // Preserve the opposite edge, physical display bounds and positive area.
                int l = start.left, t = start.top, r = start.right, b = start.bottom;
                if ((edges & 1) != 0) l = Math.max(display.left, l + (int) delta.x);
                if ((edges & 2) != 0) r = Math.min(display.right, r + (int) delta.x);
                if ((edges & 4) != 0) t = Math.max(display.top, t + (int) delta.y);
                if ((edges & 8) != 0) b = Math.min(display.bottom, b + (int) delta.y);
                boolean update = l < r && t < b
                        && (out.left != l || out.top != t || out.right != r || out.bottom != b);
                changed.setBoolean(chain.getArg(8), update);
                if (update) out.set(l, t, r, b);
                return null;
            });
            Log.i(TAG, "Installed freeform drag size hook");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Drag size hook unavailable", e);
        }
    }
}
