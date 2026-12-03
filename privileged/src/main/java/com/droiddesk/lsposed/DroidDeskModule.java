package com.droiddesk.lsposed;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed entry point.
 *
 * Scope: "android" (system_server). DroidDesk's shell talks to system_server
 * through ActivityTaskManager; these hooks only relax the checks for the
 * DroidDesk UID and force Anland's per-window Activities into freeform.
 */
public final class DroidDeskModule implements IXposedHookLoadPackage {

    private static final String TAG = "DroidDeskHooks: ";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"android".equals(lpparam.packageName)) return;

        XposedBridge.log(TAG + "loaded in system_server on SDK "
                + android.os.Build.VERSION.SDK_INT);

        try {
            PermissionHooks.install(lpparam.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "permission hooks failed: " + t);
        }

        try {
            WindowHooks.install(lpparam.classLoader);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "window hooks failed: " + t);
        }
    }
}
