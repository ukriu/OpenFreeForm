package dev.ukriu.openfreeform;

import android.content.pm.PackageManager;
import android.util.Log;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.error.HookFailedError;

public final class FreeformModule extends XposedModule {
    private static final String TAG = "OpenFreeform";

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        try {
            // The one-argument check in ATMS delegates to this overload with version zero.
            Class<?> pm = Class.forName("android.app.ApplicationPackageManager",
                    false, param.getClassLoader());
            hook(pm.getDeclaredMethod("hasSystemFeature", String.class, int.class)).intercept(chain -> {
                if (PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT.equals(chain.getArg(0))
                        && Integer.valueOf(0).equals(chain.getArg(1))) {
                    return true;
                }
                return chain.proceed();
            });
            Log.i(TAG, "Installed freeform feature hook in system_server");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError
                 | HookFailedError failure) {
            Log.e(TAG, "Cannot install freeform feature hook on this ROM", failure);
        }
    }
}
