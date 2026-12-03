package com.droiddesk.lsposed;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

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

        markActive();
    }

    /**
     * Leaves a boot-scoped marker for the DroidDesk UI. LSPosed has no official
     * "is my module loaded?" API, and the shell runs in a different process.
     * The boot_id lets the app reject a marker left over from a previous boot.
     */
    private static void markActive() {
        try {
            String bootId = readFirstLine("/proc/sys/kernel/random/boot_id");
            if (bootId.isEmpty()) return;
            try (FileOutputStream out = new FileOutputStream(
                    new File("/data/system/droiddesk_hooks"), false)) {
                out.write(bootId.getBytes(StandardCharsets.UTF_8));
                out.write('\n');
                out.write(String.valueOf(System.currentTimeMillis())
                        .getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable t) {
            // Some ROMs deny system_server direct writes here; the shell still
            // works, it just cannot show the hook as active.
            XposedBridge.log(TAG + "cannot write hook marker: " + t);
        }
    }

    private static String readFirstLine(String path) {
        File file = new File(path);
        if (!file.isFile()) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[128];
            int n = in.read(buf);
            if (n <= 0) return "";
            String s = new String(buf, 0, n, StandardCharsets.UTF_8);
            int nl = s.indexOf('\n');
            return (nl >= 0 ? s.substring(0, nl) : s).trim();
        } catch (Throwable t) {
            return "";
        }
    }
}
