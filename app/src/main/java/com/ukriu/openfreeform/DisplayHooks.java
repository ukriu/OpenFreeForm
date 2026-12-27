package com.ukriu.openfreeform;

import android.app.TaskInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.util.Log;
import android.view.WindowInsets;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.error.HookFailedError;

final class DisplayHooks {
    private static final String TAG = "OpenFreeform";
    private static final String WM = "com.android.server.wm.";

    static void installFramework(FreeformModule module, ClassLoader loader) {
        try {
            Class<?> task = loader.loadClass(WM + "Task");
            Method compute = task.getDeclaredMethod("computeFreeformBounds", Rect.class, Configuration.class);
            Method display = loader.loadClass(WM + "WindowContainer").getDeclaredMethod("getDisplayContent");
            Method stable = loader.loadClass(WM + "DisplayContent").getDeclaredMethod("getStableRect", Rect.class);
            display.setAccessible(true);
            stable.setAccessible(true);
            module.hook(compute).intercept(chain -> {
                Object result = chain.proceed();
                Rect bounds = (Rect) chain.getArg(0);
                Object screen = display.invoke(chain.getThisObject());
                if (screen != null && !bounds.isEmpty()) {
                    Rect area = new Rect();
                    stable.invoke(screen, area);
                    fit(bounds, area);
                }
                return result;
            });
            Log.i(TAG, "Installed freeform display fit");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Display fit unavailable", e);
        }

        try {
            Class<?> policy = loader.loadClass(WM + "InsetsPolicy");
            Class<?> window = loader.loadClass(WM + "WindowState");
            Field owner = policy.getDeclaredField("mPolicy");
            Method top = owner.getType().getDeclaredMethod("getTopFullscreenOpaqueWindow");
            Method requested = window.getDeclaredMethod("getRequestedVisibleTypes");
            Method mode = loader.loadClass(WM + "ConfigurationContainer").getDeclaredMethod("getWindowingMode");
            owner.setAccessible(true);
            top.setAccessible(true);
            requested.setAccessible(true);
            mode.setAccessible(true);
            int bars = WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars();
            Method update = policy.getDeclaredMethod("updateSystemBars",
                    window, int.class, int.class, boolean.class);
            module.hook(update).intercept(chain -> {
                // Only relax the multi-window override when an actual fullscreen
                // app requests immersive mode. Preserve explicit system policy flags.
                if (Boolean.TRUE.equals(chain.getArg(3))) {
                    Object app = top.invoke(owner.get(chain.getThisObject()));
                    if (app != null && Integer.valueOf(1).equals(mode.invoke(app))
                            && ((int) requested.invoke(app) & bars) != bars) {
                        return chain.proceed(new Object[]{chain.getArg(0), chain.getArg(1),
                                chain.getArg(2), false});
                    }
                }
                return chain.proceed();
            });
            Log.i(TAG, "Installed immersive bar policy");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Immersive bar policy unavailable", e);
        }
    }

    // Work on the resolved bounds only. The requested portrait bounds remain
    // available when rotating back. Never stretch one axis independently.
    static void fit(Rect bounds, Rect area) {
        if (area.isEmpty() || bounds.isEmpty() || area.contains(bounds)) return;
        float scale = Math.min(1f, Math.min((float) area.width() / bounds.width(),
                (float) area.height() / bounds.height()));
        int width = Math.max(1, Math.round(bounds.width() * scale));
        int height = Math.max(1, Math.round(bounds.height() * scale));
        int left = Math.max(area.left, Math.min(area.right - width, bounds.centerX() - width / 2));
        int top = Math.max(area.top, Math.min(area.bottom - height, bounds.centerY() - height / 2));
        bounds.set(left, top, left + width, top + height);
    }

    @android.annotation.SuppressLint("BlockedPrivateApi") // Runs in the SystemUI process.
    static void installCaption(FreeformModule module, ClassLoader loader) {
        try {
            Class<?> decor = loader.loadClass("com.android.wm.shell.windowdecor.DefaultWindowDecoration");
            Field window = Configuration.class.getDeclaredField("windowConfiguration");
            Method maxBounds = window.getType().getDeclaredMethod("getMaxBounds");
            Method mode = TaskInfo.class.getDeclaredMethod("getWindowingMode");
            Field configuration = TaskInfo.class.getDeclaredField("configuration");
            window.setAccessible(true);
            maxBounds.setAccessible(true);
            mode.setAccessible(true);
            configuration.setAccessible(true);
            for (Method relayout : decor.getDeclaredMethods()) {
                if (!relayout.getName().equals("getRelayoutParams") || relayout.getParameterCount() == 0
                        || !TaskInfo.class.isAssignableFrom(relayout.getParameterTypes()[0])) continue;
                Field config = relayout.getReturnType().getDeclaredField("windowDecorConfig");
                config.setAccessible(true);
                module.hook(relayout).intercept(chain -> {
                    Object params = chain.proceed();
                    Object task = chain.getArg(0);
                    if (params == null || !Integer.valueOf(5).equals(mode.invoke(task))) return params;
                    Configuration app = (Configuration) configuration.get(task);
                    Rect screen = (Rect) maxBounds.invoke(window.get(app));
                    Configuration base = (Configuration) config.get(params);
                    if (base == null || screen.isEmpty() || app.densityDpi <= 0) return params;
                    // Use display orientation, not the floating app's orientation.
                    // A private configuration scales the header, icons and hit boxes together.
                    Configuration compact = new Configuration(base);
                    float heightDp = screen.height() * 160f / app.densityDpi;
                    float factor = Math.max(.60f, Math.min(.80f, heightDp / 640f));
                    compact.densityDpi = Math.round(app.densityDpi * factor);
                    config.set(params, compact);
                    return params;
                });
                Log.i(TAG, "Installed adaptive caption density");
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Adaptive caption unavailable", e);
        }
    }
}
