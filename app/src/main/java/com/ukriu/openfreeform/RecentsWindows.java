package com.ukriu.openfreeform;

import android.app.TaskInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;

import io.github.libxposed.api.error.HookFailedError;

/** Keeps task stacking changes inside WM Shell's Recents transaction. */
final class RecentsWindows {
    private final LinkedHashMap<Integer, Object> suspended = new LinkedHashMap<>();
    private final java.util.ArrayList<android.view.SurfaceControl> hidden = new java.util.ArrayList<>();
    private Object taskOrganizer;
    private final WindowControls windows;

    RecentsWindows(WindowControls windows) {
        this.windows = windows;
    }

    private int generation;
    private volatile boolean overviewVisible;
    private Handler transitionThread;
    private boolean animationRunning;

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    void install(FreeformModule module, ClassLoader loader) {
        try {
            Class<?> handler = loader.loadClass("com.android.wm.shell.recents.RecentsTransitionHandler");
            Class<?> controller = loader.loadClass(handler.getName() + "$RecentsController");
            Class<?> transaction = loader.loadClass("android.window.WindowContainerTransaction");
            Class<?> token = loader.loadClass("android.window.WindowContainerToken");
            Field organizer = handler.getDeclaredField("mShellTaskOrganizer");
            organizer.setAccessible(true);
            Method tasks = organizer.getType().getMethod("getRunningTasks", int.class);
            Method pin = transaction.getMethod("setAlwaysOnTop", token, boolean.class);
            Method mode = TaskInfo.class.getMethod("isFreeform");
            Field handle = TaskInfo.class.getField("token");
            for (java.lang.reflect.Constructor<?> constructor : handler.getDeclaredConstructors()) {
                module.hook(constructor).intercept(chain -> {
                    Object result = chain.proceed();
                    taskOrganizer = organizer.get(chain.getThisObject());
                    return result;
                });
            }
            Handler shell = new Handler(Looper.myLooper());
            shell.post(new Runnable() {
                int attempts;
                @Override public void run() {
                    try {
                        android.content.Context context = (android.content.Context) Class.forName("android.app.ActivityThread")
                                .getMethod("currentApplication").invoke(null);
                        if (context == null) {
                            if (++attempts < 50) shell.postDelayed(this, 100);
                            return;
                        }
                        context.registerReceiver(new android.content.BroadcastReceiver() {
                            @Override public void onReceive(android.content.Context ctx, android.content.Intent intent) {
                                overviewVisible = intent.getBooleanExtra("visible", false);
                                Handler dispatch = transitionThread == null ? shell : transitionThread;
                                dispatch.post(() -> {
                                    if (overviewVisible) dispatch.postDelayed(() -> {
                                        if (overviewVisible) {
                                            suspendForOverview(transaction, pin, handle, mode);
                                            hideLiveWindows();
                                        }
                                    }, 120);
                                    else if (!animationRunning) {
                                        int expected = generation;
                                        dispatch.postDelayed(() -> {
                                            if (generation == expected && !overviewVisible && !animationRunning) {
                                                restore(transaction, pin, handle, mode);
                                            }
                                        }, 250);
                                    }
                                });
                            }
                        }, new android.content.IntentFilter("com.ukriu.openfreeform.OVERVIEW"),
                                "android.permission.MANAGE_ACTIVITY_TASKS", shell, android.content.Context.RECEIVER_EXPORTED);
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        Log.w("OpenFreeform", "Cannot register Overview visibility receiver", e);
                    }
                }
            });
            for (Method start : handler.getDeclaredMethods()) {
                if (!start.getName().equals("startRecentsTransition") || start.getParameterCount() != 6) continue;
                module.hook(start).intercept(chain -> {
                    taskOrganizer = organizer.get(chain.getThisObject());
                    transitionThread = new Handler(Looper.myLooper());
                    generation++;
                    animationRunning = true;
                    Object tx = chain.getArg(3);
                    if (tx == null) tx = transaction.getConstructor().newInstance();
                    List<?> running = (List<?>) tasks.invoke(organizer.get(chain.getThisObject()), 0);
                    for (Object item : running) {
                        TaskInfo task = (TaskInfo) item;
                        if (!(boolean) mode.invoke(task)) continue;
                        Object taskToken = handle.get(task);
                        pin.invoke(tx, taskToken, false);
                        transaction.getMethod("reorder", token, boolean.class).invoke(tx, taskToken, false);
                        suspended.put(task.taskId, taskToken);
                    }
                    Object[] args = chain.getArgs().toArray();
                    args[3] = tx;
                    try {
                        return chain.proceed(args);
                    } catch (Throwable e) {
                        animationRunning = false;
                        restore(transaction, pin, handle, mode);
                        throw e;
                    }
                });
            }
            module.hook(controller.getDeclaredMethod("cleanUp")).intercept(chain -> {
                Object result = chain.proceed();
                animationRunning = false;
                int expected = generation;
                new Handler(Looper.myLooper()).postDelayed(() -> {
                    if (generation == expected && !overviewVisible && !animationRunning) restore(transaction, pin, handle, mode);
                }, 250);
                return result;
            });
            Log.i("OpenFreeform", "Installed Shell Recents task stacking");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | HookFailedError e) {
            Log.w("OpenFreeform", "Shell Recents integration unavailable", e);
        }
    }

    private void suspendForOverview(Class<?> transaction, Method pin, Field token, Method freeform) {
        try {
            Class<?> manager = Class.forName("android.app.ActivityTaskManager");
            List<?> tasks = (List<?>) manager.getMethod("getTasks", int.class)
                    .invoke(manager.getMethod("getInstance").invoke(null), 100);
            Object tx = transaction.getConstructor().newInstance();
            for (Object item : tasks) {
                TaskInfo task = (TaskInfo) item;
                if (!(boolean) freeform.invoke(task) || TaskInfo.class.getField("displayId").getInt(task) != 0) continue;
                Object current = token.get(task);
                suspended.put(task.taskId, current);
                pin.invoke(tx, current, false);
                transaction.getMethod("reorder", token.getType(), boolean.class).invoke(tx, current, false);
            }
            Class<?> organizer = Class.forName("android.window.WindowOrganizer");
            organizer.getMethod("applyTransaction", transaction)
                    .invoke(organizer.getConstructor().newInstance(), tx);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("OpenFreeform", "Cannot suspend Overview windows", e);
        }
    }

    private void hideLiveWindows() {
        windows.setPreviewsSuppressed(true);
        try {
            Field tasks = taskOrganizer.getClass().getDeclaredField("mTasks");
            tasks.setAccessible(true);
            android.util.SparseArray<?> appeared = (android.util.SparseArray<?>) tasks.get(taskOrganizer);
            try (android.view.SurfaceControl.Transaction tx = new android.view.SurfaceControl.Transaction()) {
                for (int id : suspended.keySet()) {
                    Object item = appeared.get(id);
                    if (item == null) continue;
                    android.view.SurfaceControl surface = (android.view.SurfaceControl)
                            item.getClass().getMethod("getLeash").invoke(item);
                    if (surface.isValid()) {
                        tx.setAlpha(surface, 0f);
                        if (!hidden.contains(surface)) hidden.add(surface);
                    }
                }
                tx.apply();
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("OpenFreeform", "Cannot hide live Overview windows", e);
        }
    }

    private void restore(Class<?> transaction, Method pin, Field token, Method freeform) {
        windows.setPreviewsSuppressed(false);
        try (android.view.SurfaceControl.Transaction tx = new android.view.SurfaceControl.Transaction()) {
            windows.addMinimizedTransforms(tx);
            for (android.view.SurfaceControl surface : hidden) if (surface.isValid()) tx.setAlpha(surface, 1f);
            tx.apply();
        }
        hidden.clear();
        if (suspended.isEmpty()) return;
        try {
            Class<?> manager = Class.forName("android.app.ActivityTaskManager");
            List<?> tasks = (List<?>) manager.getMethod("getTasks", int.class)
                    .invoke(manager.getMethod("getInstance").invoke(null), 100);
            Object tx = transaction.getConstructor().newInstance();
            for (int index = tasks.size() - 1; index >= 0; index--) {
                TaskInfo task = (TaskInfo) tasks.get(index);
                Object current = token.get(task);
                if (!current.equals(suspended.get(task.taskId)) || !(boolean) freeform.invoke(task)) continue;
                pin.invoke(tx, current, true);
                transaction.getMethod("reorder", token.getType(), boolean.class).invoke(tx, current, true);
            }
            Class<?> organizer = Class.forName("android.window.WindowOrganizer");
            organizer.getMethod("applyTransaction", transaction)
                    .invoke(organizer.getConstructor().newInstance(), tx);
            suspended.clear();
            new Handler(Looper.myLooper()).post(windows::reapplyMinimizedTransforms);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("OpenFreeform", "Cannot restore Recents task stacking", e);
        }
    }
}
