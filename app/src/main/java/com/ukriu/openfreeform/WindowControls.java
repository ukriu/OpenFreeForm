package com.ukriu.openfreeform;

import android.animation.ValueAnimator;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.view.animation.PathInterpolator;
import android.app.ActivityManager.RunningTaskInfo;
import android.app.TaskInfo;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.PointF;
import android.graphics.drawable.GradientDrawable;
import android.view.WindowInsets;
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

    private boolean previewsSuppressed;
    private View hint;
    private int hintSide;

    private static int corner(Context context, MotionEvent event) {
        Rect area = screen(context);
        int zone = Math.min(dp(context, 88), area.width() / 4);
        if (event.getRawY() > zone + dp(context, 32)) return 0;
        if (event.getRawX() <= zone) return -1;
        return event.getRawX() >= area.right - zone ? 1 : 0;
    }

    private void hint(Context context, int side, Rect bounds) {
        if (side == hintSide) return;
        if (hint != null) {
            View leaving = hint;
            leaving.animate().cancel();
            leaving.animate().alpha(0f).scaleX(.82f).scaleY(.82f)
                    .translationY(-dp(context, 6)).setDuration(140)
                    .setInterpolator(new PathInterpolator(.4f, 0f, 1f, 1f))
                    .withEndAction(() -> {
                        if (leaving.getParent() != null) {
                            leaving.getContext().getSystemService(WindowManager.class).removeViewImmediate(leaving);
                        }
                    }).start();
            hint = null;
            hintSide = 0;
        }
        if (side == 0) return;
        View marker = new View(context);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(context, 6));
        boolean dark = (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int fill = context.getColor(dark ? android.R.color.system_accent1_800
                : android.R.color.system_accent1_100);
        int outline = context.getColor(dark ? android.R.color.system_accent1_200
                : android.R.color.system_accent1_600);
        shape.setColor((fill & 0x00ffffff) | 0xe6000000);
        shape.setStroke(dp(context, 2), outline);
        marker.setBackground(shape);
        Rect area = screen(context);
        float maxWidth = Math.min(dp(context, 128), area.width() * .30f);
        float maxHeight = Math.min(dp(context, 128), area.height() * .20f);
        float scale = Math.min(maxWidth / bounds.width(), maxHeight / bounds.height());
        int width = Math.max(1, Math.round(bounds.width() * scale));
        int height = Math.max(1, Math.round(bounds.height() * scale));
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | (side < 0 ? Gravity.LEFT : Gravity.RIGHT);
        layout.x = dp(context, 10);
        layout.y = dp(context, 8);
        layout.setTitle("OpenFreeform minimize target");
        context.getSystemService(WindowManager.class).addView(marker, layout);
        hint = marker;
        hintSide = side;
        marker.setAlpha(0f);
        marker.setScaleX(.82f);
        marker.setScaleY(.82f);
        marker.setTranslationY(-dp(context, 6));
        marker.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(180).setInterpolator(new PathInterpolator(.2f, 0f, 0f, 1f)).start();
    }

    void setPreviewsSuppressed(boolean suppressed) {
        previewsSuppressed = suppressed;
    }

    @android.annotation.TargetApi(33)
    void addMinimizedTransforms(SurfaceControl.Transaction transaction) {
        if (previewsSuppressed) return;
        for (int index = 0; index < previews.size(); index++) {
            Preview preview = previews.valueAt(index);
            if (preview.restoring || !preview.surface.isValid()
                    || (preview.animation != null && preview.animation.isRunning())) continue;
            // Recents can leave the task leash below the fullscreen task even
            // after its logical always-on-top state is restored. This layer is
            // local to the task display area, below system windows.
            transaction.setLayer(preview.surface, Integer.MAX_VALUE)
                    .setAlpha(preview.surface, 1f)
                    .setScale(preview.surface, preview.currentScale, preview.currentScale)
                    .setPosition(preview.surface, preview.currentX, preview.currentY);
        }
    }

    @android.annotation.TargetApi(33)
    void reapplyMinimizedTransforms() {
        if (previews.size() == 0) return;
        try (SurfaceControl.Transaction transaction = new SurfaceControl.Transaction()) {
            addMinimizedTransforms(transaction);
            transaction.apply();
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot reapply minimized window transforms", e);
        }
    }

    void install(FreeformModule module, ClassLoader loader) {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            Class<?> model = loader.loadClass(DECOR + "DesktopModeWindowDecorViewModel");
            Class<?> actions = loader.loadClass(model.getName() + "$DefaultWindowDecorationActions");
            module.hook(actions.getDeclaredMethod("onClose", RunningTaskInfo.class)).intercept(chain -> {
                RunningTaskInfo task = (RunningTaskInfo) chain.getArg(0);
                try {
                    if (!eligible(task)) return chain.proceed();
                    Context context = (Context) field(chain.getThisObject(), "mContext");
                    restore(task.taskId);
                    returnToHome(context, task);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    Log.w(TAG, "Cannot send window to the background", e);
                }
                return null;
            });
            module.hook(model.getDeclaredMethod("onTaskInfoChanged", RunningTaskInfo.class)).intercept(chain -> {
                Object result = chain.proceed();
                RunningTaskInfo task = (RunningTaskInfo) chain.getArg(0);
                if (previews.get(task.taskId) != null) {
                    // Relayout applies its surface transaction before this queued update.
                    new android.os.Handler(android.os.Looper.myLooper()).post(this::reapplyMinimizedTransforms);
                }
                return result;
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
            installIndicator(module, loader);
            Class<?> listener = loader.loadClass(DECOR + "DesktopModeTouchEventListener");
            module.hook(listener.getDeclaredMethod("handleMotionEvent", View.class, MotionEvent.class))
                    .intercept(chain -> {
                        MotionEvent event = (MotionEvent) chain.getArg(1);
                        Object target = chain.getThisObject();
                        MotionEvent down = null;
                        int action = event.getActionMasked();
                        if (action == MotionEvent.ACTION_MOVE && starts.containsKey(target)) {
                            Object result = chain.proceed();
                            try {
                                Context ctx = ((View) chain.getArg(0)).getContext();
                                int side = corner(ctx, event);
                                Rect bounds = null;
                                if (side != 0 && Boolean.TRUE.equals(field(target, "mIsDragging"))) {
                                    Object controls = field(target, "mWindowDecorationActions");
                                    RunningTaskInfo task = (RunningTaskInfo) call(decoration(controls,
                                            (int) field(target, "mTaskId")), "getTaskInfo");
                                    if (!eligible(task)) side = 0;
                                    else {
                                        Object config = TaskInfo.class.getField("configuration").get(task);
                                        bounds = new Rect((Rect) call(field(config, "windowConfiguration"), "getBounds"));
                                        if (bounds.isEmpty()) side = 0;
                                    }
                                } else side = 0;
                                hint(ctx, side, bounds);
                            } catch (ReflectiveOperationException | RuntimeException e) {
                                Log.w(TAG, "Corner marker unavailable", e);
                            }
                            return result;
                        }
                        if (action != MotionEvent.ACTION_MOVE && hint != null) hint(hint.getContext(), 0, null);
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
                                int side = corner(context, event);
                                left = side < 0;
                                if (side == 0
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

    private void installIndicator(FreeformModule module, ClassLoader loader) {
        try {
            String name = "com.android.wm.shell.desktopmode.DesktopModeVisualIndicator";
            Class<?> indicator = loader.loadClass(name);
            Field start = indicator.getDeclaredField("mDragStartState");
            start.setAccessible(true);
            Object none = loader.loadClass(name + "$IndicatorType").getField("NO_INDICATOR").get(null);
            module.hook(indicator.getDeclaredMethod("calculateIndicatorType", int.class, PointF.class))
                    .intercept(chain -> {
                        Enum<?> source = (Enum<?>) start.get(chain.getThisObject());
                        if (source != null && source.name().equals("FROM_FREEFORM")
                                && Integer.valueOf(0).equals(chain.getArg(0))) return none;
                        return chain.proceed();
                    });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w(TAG, "Native indicator hook unavailable", e);
        }
    }

    private static void returnToHome(Context context, RunningTaskInfo task) throws ReflectiveOperationException {
        Class<?> type = Class.forName("android.window.WindowContainerTransaction");
        Class<?> tokenType = Class.forName("android.window.WindowContainerToken");
        Class<?> organizer = Class.forName("android.window.WindowOrganizer");
        Object token = TaskInfo.class.getField("token").get(task);
        Object transaction = type.getConstructor().newInstance();
        type.getMethod("setAlwaysOnTop", tokenType, boolean.class).invoke(transaction, token, false);
        organizer.getMethod("applyTransaction", type)
                .invoke(organizer.getConstructor().newInstance(), transaction);
        // Keep this task in front until Home starts so it receives Android's
        // user-leaving lifecycle and can choose its normal background behavior.
        android.content.Intent home = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_HOME)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(home);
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
        Preview preview = new Preview(context, task, surface, bounds,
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
        float currentScale = 1f;
        float currentX;
        float currentY;
        boolean restoring;

        final RunningTaskInfo task;
        float tapY = Float.NaN;

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) tapY = event.getRawY();
            return super.onTouchEvent(event);
        }

        Preview(Context context, RunningTaskInfo task, SurfaceControl surface, Rect bounds, boolean left) {
            super(context);
            this.task = task;
            this.id = task.taskId;
            this.surface = surface;
            this.bounds = bounds;
            currentX = bounds.left;
            currentY = bounds.top;
            this.left = left;
            wm = context.getSystemService(WindowManager.class);
            setContentDescription("Restore window");
            setOnClickListener(v -> {
                if (restoring) return;
                try {
                    android.view.WindowMetrics metrics = wm.getMaximumWindowMetrics();
                    Rect area = new Rect(metrics.getBounds());
                    android.graphics.Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    area.set(area.left + insets.left, area.top + insets.top,
                            area.right - insets.right, area.bottom - insets.bottom);
                    Rect destination = new Rect(bounds);
                    int margin = dp(getContext(), 8);
                    int height = bounds.height();
                    float y = Float.isNaN(tapY) ? bottom - getHeight() / 2f : tapY;
                    int top = Math.max(area.top, Math.min(area.bottom - height,
                            Math.round(y) - dp(getContext(), 20)));
                    int x = left ? area.left + margin : area.right - bounds.width() - margin;
                    destination.offsetTo(Math.max(area.left, Math.min(area.right - bounds.width(), x)), top);
                    restoring = true;
                    setEnabled(false);
                    animateTo(1f, destination.left, destination.top, () -> {
                        try {
                            Class<?> type = Class.forName("android.window.WindowContainerTransaction");
                            Class<?> organizer = Class.forName("android.window.WindowOrganizer");
                            Object tx = type.getConstructor().newInstance();
                            Object token = TaskInfo.class.getField("token").get(task);
                            type.getMethod("setBounds", Class.forName("android.window.WindowContainerToken"), Rect.class)
                                    .invoke(tx, token, destination);
                            organizer.getMethod("applyTransaction", type)
                                    .invoke(organizer.getConstructor().newInstance(), tx);
                            bounds.set(destination);
                        } catch (ReflectiveOperationException | RuntimeException e) {
                            Log.w(TAG, "Cannot move restored window", e);
                        }
                        restore(id);
                    });
                } catch (RuntimeException e) {
                    Log.w(TAG, "Cannot animate restored window", e);
                    restore(id);
                }
            });
        }

        private void animateTo(float targetScale, float targetX, float targetY, Runnable completion) {
            if (animation != null) animation.cancel();
            float startScale = currentScale;
            float startX = currentX;
            float startY = currentY;
            animation = ValueAnimator.ofFloat(0f, 1f);
            animation.setDuration(300);
            animation.setInterpolator(new PathInterpolator(.2f, 0f, 0f, 1f));
            animation.addUpdateListener(anim -> {
                if (previews.get(id) != this) return;
                float progress = (float) anim.getAnimatedValue();
                try {
                    transform(startScale + (targetScale - startScale) * progress,
                            startX + (targetX - startX) * progress,
                            startY + (targetY - startY) * progress);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Preview animation interrupted", e);
                    restore(id);
                }
            });
            animation.addListener(new AnimatorListenerAdapter() {
                boolean cancelled;
                @Override public void onAnimationCancel(Animator animator) { cancelled = true; }
                @Override public void onAnimationEnd(Animator animator) {
                    if (!cancelled && previews.get(id) == Preview.this && completion != null) completion.run();
                }
            });
            animation.start();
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
            transform(1f, bounds.left + dx, bounds.top + dy);
            animateTo(scale, endX, endY, null);
        }

        @android.annotation.TargetApi(33) // install() skips older versions.
        void transform(float scale, float x, float y) {
            currentScale = scale;
            currentX = x;
            currentY = y;
            if (!surface.isValid() || previewsSuppressed) return;
            try (SurfaceControl.Transaction tx = new SurfaceControl.Transaction()) {
                tx.setLayer(surface, Integer.MAX_VALUE).setAlpha(surface, 1f)
                        .setScale(surface, scale, scale).setPosition(surface, x, y).apply();
            }
        }

        @Override protected void onConfigurationChanged(Configuration newConfig) {
            super.onConfigurationChanged(newConfig);
            post(() -> restore(id));
        }
    }
}
