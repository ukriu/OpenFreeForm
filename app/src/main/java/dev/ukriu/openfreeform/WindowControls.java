package dev.ukriu.openfreeform;

import android.animation.ValueAnimator;
import android.view.animation.PathInterpolator;
import android.app.ActivityManager.RunningTaskInfo;
import android.app.TaskInfo;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceControl;
import android.view.View;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

import io.github.libxposed.api.error.HookFailedError;

/** Runs on the WM Shell thread inside SystemUI. */
final class WindowControls {
    private static final String TAG = "OpenFreeform";
    private static final String DECOR = "com.android.wm.shell.windowdecor.";
    private final SparseArray<Preview> previews = new SparseArray<>();
    private final WeakHashMap<Object, MotionEvent> starts = new WeakHashMap<>();

    void install(FreeformModule module, ClassLoader loader) {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            Class<?> model = loader.loadClass(DECOR + "DesktopModeWindowDecorViewModel");
            Class<?> actions = loader.loadClass(model.getName() + "$DefaultWindowDecorationActions");
            module.hook(actions.getDeclaredMethod("onClose", RunningTaskInfo.class)).intercept(chain -> {
                RunningTaskInfo task = (RunningTaskInfo) chain.getArg(0);
                try {
                    if (eligible(task)) {
                        Object service = Class.forName("android.app.ActivityTaskManager")
                                .getMethod("getService").invoke(null);
                        Method remove = Class.forName("android.app.IActivityTaskManager")
                                .getMethod("removeTask", int.class);
                        if (Boolean.TRUE.equals(remove.invoke(service, task.taskId))) {
                            restore(task.taskId);
                            return null;
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException e) {
                    Log.w(TAG, "Close failed", e);
                }
                return chain.proceed();
            });
            module.hook(model.getDeclaredMethod("onTaskVanished", RunningTaskInfo.class))
                    .intercept(chain -> {
                        restore(((RunningTaskInfo) chain.getArg(0)).taskId);
                        return chain.proceed();
                    });
            module.hook(actions.getDeclaredMethod("onMinimize", RunningTaskInfo.class)).intercept(chain -> {
                RunningTaskInfo task = (RunningTaskInfo) chain.getArg(0);
                try {
                    Object actionsObject = chain.getThisObject();
                    if (eligible(task) && minimize(actionsObject, task, null, 0, 0)) return null;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    Log.w(TAG, "Minimize failed", e);
                }
                return chain.proceed();
            });
            Class<?> listener = loader.loadClass(DECOR + "DesktopModeTouchEventListener");
            module.hook(listener.getDeclaredMethod("handleMotionEvent", View.class, MotionEvent.class))
                    .intercept(chain -> {
                        MotionEvent event = (MotionEvent) chain.getArg(1);
                        Object target = chain.getThisObject();
                        MotionEvent down = null;
                        int action = event.getActionMasked();
                        if (action == MotionEvent.ACTION_DOWN) {
                            recycle(starts.put(target, MotionEvent.obtain(event)));
                        } else if (action == MotionEvent.ACTION_CANCEL) {
                            recycle(starts.remove(target));
                        } else if (action == MotionEvent.ACTION_UP) {
                            down = starts.remove(target);
                        }
                        if (down == null) return chain.proceed();
                        try {
                            Object controls;
                            RunningTaskInfo task;
                            boolean left;
                            try {
                                controls = field(target, "mWindowDecorationActions");
                                Context context = (Context) field(controls, "mContext");
                                Rect screen = screen(context);
                                int zone = Math.min(dp(context, 88), screen.width() / 4);
                                left = event.getRawX() <= zone;
                                if ((!left && event.getRawX() < screen.right - zone)
                                        || event.getRawY() > zone + dp(context, 32)
                                        || !Boolean.TRUE.equals(field(target, "mIsDragging"))) {
                                    controls = null;
                                }
                                task = controls == null ? null : (RunningTaskInfo) call(
                                        decoration(controls, (int) field(target, "mTaskId")), "getTaskInfo");
                                if (task != null && !eligible(task)) task = null;
                            } catch (ReflectiveOperationException | RuntimeException e) {
                                Log.w(TAG, "Corner gesture unavailable", e);
                                task = null;
                                controls = null;
                                left = false;
                            }
                            if (task == null) return chain.proceed();
                            // End Shell's drag at its starting point, preserving the restore bounds.
                            MotionEvent up = MotionEvent.obtain(down.getDownTime(), event.getEventTime(),
                                    MotionEvent.ACTION_UP, down.getRawX(), down.getRawY(), 0);
                            up.setSource(event.getSource());
                            try {
                                Object result = chain.proceed(new Object[]{chain.getArg(0), up});
                                try {
                                    minimize(controls, task, left, event.getRawX() - down.getRawX(),
                                            event.getRawY() - down.getRawY());
                                } catch (ReflectiveOperationException | RuntimeException e) {
                                    Log.w(TAG, "Corner minimize failed", e);
                                }
                                return result;
                            } finally {
                                up.recycle();
                            }
                        } finally {
                            down.recycle();
                        }
                    });
            for (Method action : actions.getDeclaredMethods()) {
                Class<?>[] params = action.getParameterTypes();
                if (!action.getName().equals("onMaximizeOrRestore") || params.length == 0
                        || params[0] != int.class || action.getReturnType() != void.class) continue;
                module.hook(action).intercept(chain -> {
                    try {
                        int id = (int) chain.getArg(0);
                        Object decor = decoration(chain.getThisObject(), id);
                        RunningTaskInfo task = (RunningTaskInfo) call(decor, "getTaskInfo");
                        if (eligible(task)) {
                            restore(id);
                            fullscreen(task, field(field(chain.getThisObject(), "mViewModel"), "mTransitions"));
                            return null;
                        }
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        Log.w(TAG, "Cannot return task to fullscreen", e);
                    }
                    return chain.proceed();
                });
            }
            Log.i(TAG, "Installed freeform window controls");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Some window controls unavailable", e);
        }
    }

    // Change the existing task atomically, including its stacking policy.
    private static void fullscreen(RunningTaskInfo task, Object transitions) throws ReflectiveOperationException {
        Class<?> type = Class.forName("android.window.WindowContainerTransaction");
        Class<?> tokenType = Class.forName("android.window.WindowContainerToken");
        Class<?> handler = transitions.getClass().getClassLoader().loadClass(
                "com.android.wm.shell.transition.Transitions$TransitionHandler");
        Object token = TaskInfo.class.getField("token").get(task);
        Object tx = type.getConstructor().newInstance();
        type.getMethod("setAlwaysOnTop", tokenType, boolean.class).invoke(tx, token, false);
        type.getMethod("setWindowingMode", tokenType, int.class).invoke(tx, token, 1);
        type.getMethod("setBounds", tokenType, Rect.class).invoke(tx, token, new Rect());
        type.getMethod("reorder", tokenType, boolean.class).invoke(tx, token, true);
        // TRANSIT_CHANGE updates the surface crop and removes the freeform caption.
        transitions.getClass().getMethod("startTransition", int.class, type, handler)
                .invoke(transitions, 6, tx, null);
    }

    private static void recycle(MotionEvent event) {
        if (event != null) event.recycle();
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    private static boolean eligible(RunningTaskInfo task) throws ReflectiveOperationException {
        return TaskInfo.class.getField("displayId").getInt(task) == 0
                && Boolean.TRUE.equals(call(task, "isFreeform"));
    }

    private static Object decoration(Object actions, int id) throws ReflectiveOperationException {
        return ((SparseArray<?>) field(field(actions, "mViewModel"), "mWindowDecorByTaskId")).get(id);
    }

    private static Rect screen(Context context) {
        return context.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private boolean minimize(Object actions, RunningTaskInfo task, Boolean left, float dx, float dy)
            throws ReflectiveOperationException {
        int id = task.taskId;
        if (previews.get(id) != null) return true;
        Context context = (Context) field(actions, "mContext");
        SurfaceControl surface = (SurfaceControl) call(decoration(actions, id), "getTaskSurface");
        Object config = TaskInfo.class.getField("configuration").get(task);
        Rect bounds = new Rect((Rect) call(field(config, "windowConfiguration"), "getBounds"));
        if (bounds.isEmpty() || !surface.isValid()) return false;
        Preview preview = new Preview(context, id, surface, bounds,
                left == null ? bounds.centerX() < screen(context).centerX() : left);
        previews.put(id, preview);
        try {
            preview.show(dx, dy);
            return true;
        } catch (RuntimeException e) {
            restore(id);
            throw e;
        }
    }

    private void restore(int id) {
        Preview preview = previews.get(id);
        if (preview == null) return;
        previews.remove(id);
        try {
            if (preview.animation != null) preview.animation.cancel();
            preview.transform(1f, preview.bounds.left, preview.bounds.top);
        } catch (RuntimeException e) {
            Log.w(TAG, "Task surface changed", e);
        }
        try {
            if (preview.getParent() != null) preview.wm.removeViewImmediate(preview);
        } catch (RuntimeException e) {
            Log.w(TAG, "Preview already detached", e);
        }
    }

    // Scale the existing surface, never capture app contents. The overlay only
    // handles taps on the visible half and leaves the underlying app size intact.
    private final class Preview extends View {
        final int id;
        final SurfaceControl surface;
        final Rect bounds;
        final boolean left;
        final WindowManager wm;
        int bottom;
        ValueAnimator animation;

        Preview(Context context, int id, SurfaceControl surface, Rect bounds, boolean left) {
            super(context);
            this.id = id;
            this.surface = surface;
            this.bounds = bounds;
            this.left = left;
            wm = context.getSystemService(WindowManager.class);
            setContentDescription("Restore window");
            setOnClickListener(v -> restore(id));
        }

        void show(float dx, float dy) {
            Context context = getContext();
            Rect screen = screen(context);
            float scale = Math.min((float) dp(context, 96) / bounds.width(),
                    (float) dp(context, 168) / bounds.height());
            int half = Math.round(bounds.width() * scale / 2);
            int height = Math.round(bounds.height() * scale);
            int top = dp(context, 48);
            for (int i = 0; i < previews.size(); i++) {
                Preview other = previews.valueAt(i);
                if (other != this && other.left == left) top = Math.max(top, other.bottom + dp(context, 8));
            }
            bottom = top + height;
            if (bottom > screen.bottom - dp(context, 36)) throw new IllegalStateException("Edge full");
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    Math.max(half, dp(context, 48)), height,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            p.setFitInsetsTypes(0);
            p.gravity = Gravity.TOP | (left ? Gravity.LEFT : Gravity.RIGHT);
            p.y = top;
            p.setTitle("OpenFreeform preview " + id);
            wm.addView(this, p);
            int endX = left ? -half : screen.right - half;
            int endY = top;
            animation = ValueAnimator.ofFloat(0f, 1f);
            animation.setDuration(300);
            animation.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
            animation.addUpdateListener(anim -> {
                if (previews.get(id) != this) return;
                float t = (float) anim.getAnimatedValue();
                try {
                    transform(1f + (scale - 1f) * t,
                            endX + (bounds.left + dx - endX) * (1f - t),
                            endY + (bounds.top + dy - endY) * (1f - t));
                } catch (RuntimeException e) {
                    Log.w(TAG, "Preview animation interrupted", e);
                    restore(id);
                }
            });
            animation.start();
        }

        @android.annotation.TargetApi(33) // install() skips older versions.
        void transform(float scale, float x, float y) {
            if (!surface.isValid()) return;
            try (SurfaceControl.Transaction tx = new SurfaceControl.Transaction()) {
                tx.setScale(surface, scale, scale).setPosition(surface, x, y).apply();
            }
        }

        @Override protected void onConfigurationChanged(Configuration newConfig) {
            super.onConfigurationChanged(newConfig);
            post(() -> restore(id));
        }
    }
}
