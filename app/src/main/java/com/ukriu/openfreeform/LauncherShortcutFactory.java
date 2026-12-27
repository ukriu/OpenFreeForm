package com.ukriu.openfreeform;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.Toast;

import java.lang.reflect.Constructor;

import dalvik.system.PathClassLoader;

/** Creates our shortcut subclass in a class loader that can resolve Launcher3's types. */
final class LauncherShortcutFactory {
    private static final String PKG = "com.ukriu.openfreeform";
    private final ClassLoader launcher;
    private Constructor<?> constructor;
    private Class<?> shortcutType;

    LauncherShortcutFactory(ClassLoader launcher) {
        this.launcher = launcher;
    }

    boolean isOurShortcut(Object value) {
        return shortcutType != null && shortcutType.isInstance(value);
    }

    Object create(Context context, Object host, Object item, View source, Runnable action)
            throws ReflectiveOperationException, android.content.pm.PackageManager.NameNotFoundException {
        if (constructor == null) {
            String apk = context.getPackageManager().getApplicationInfo(PKG, 0).sourceDir;
            ClassLoader bridge = new PathClassLoader(apk, launcher);
            shortcutType = bridge.loadClass(PKG + ".launcher.OpenFreeformShortcut");
            constructor = shortcutType.getConstructor(int.class, int.class,
                    launcher.loadClass("com.android.launcher3.views.ActivityContext"),
                    launcher.loadClass("com.android.launcher3.model.data.ItemInfo"),
                    View.class, Drawable.class, Runnable.class);
        }
        android.content.res.Resources resources = context.getPackageManager().getResourcesForApplication(PKG);
        int glyphId = resources.getIdentifier("select_window_2", "drawable", PKG);
        Drawable glyph = resources.getDrawable(glyphId, null);
        int fallbackIcon = launcher.loadClass("com.android.launcher3.R$drawable")
                .getField("ic_caption_desktop_button_foreground").getInt(null);
        int fallbackLabel = launcher.loadClass("com.android.launcher3.R$string")
                .getField("recent_task_option_freeform").getInt(null);
        return constructor.newInstance(fallbackIcon, fallbackLabel, host, item, source, glyph, action);
    }

    static void showFailure(Context context, Throwable failure) {
        android.util.Log.w("OpenFreeform", "Cannot launch floating window", failure);
        Toast.makeText(context, "Could not open this app in a floating window", Toast.LENGTH_SHORT).show();
    }
}
