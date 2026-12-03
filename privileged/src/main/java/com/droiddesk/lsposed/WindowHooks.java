package com.droiddesk.lsposed;

import android.app.ActivityOptions;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Forces Anland's per-window host Activity into freeform.
 *
 * Anland's daemon starts the Activity with plain `am start`; on devices where
 * Android 17 desktop mode is not active that would otherwise create a
 * fullscreen task. We set the launch windowing mode before the starter commits
 * its initial state.
 *
 * This is intentionally package-scoped: forcing every launch into freeform
 * breaks SystemUI, launchers and permission dialogs.
 */
final class WindowHooks {

    private static final String TAG = "DroidDeskHooks: ";
    private static final int WINDOWING_MODE_FREEFORM = 5;

    private static final Set<String> FORCE_FREEFORM = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "com.anlandnext"
            )));

    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private WindowHooks() {}

    static void install(ClassLoader cl) {
        try {
            Class<?> starter = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityStarter", cl);
            Set<?> hooked = XposedBridge.hookAllMethods(starter, "setInitialState",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            forceFreeform(param);
                        }
                    });
            XposedBridge.log(TAG + "ActivityStarter.setInitialState hooks: " + hooked.size());
        } catch (Throwable t) {
            XposedBridge.log(TAG + "setInitialState hook failed: " + t);
        }
    }

    private static void forceFreeform(XC_MethodHook.MethodHookParam param) {
        try {
            if (param.args.length == 0 || param.args[0] == null) return;
            Object record = param.args[0];
            Object info = XposedHelpers.getObjectField(record, "info");
            if (info == null) return;
            String pkg = (String) XposedHelpers.getObjectField(info, "packageName");
            if (pkg == null || !FORCE_FREEFORM.contains(pkg)) return;

            Object starter = param.thisObject;
            if (starter == null) return;

            Object options = XposedHelpers.getObjectField(starter, "mOptions");
            if (options == null) {
                options = ActivityOptions.makeBasic();
                XposedHelpers.setObjectField(starter, "mOptions", options);
            }
            XposedHelpers.callMethod(options, "setLaunchWindowingMode", WINDOWING_MODE_FREEFORM);
            // Keep the calculated preferred mode in sync; startActivityInner
            // consults both the options and its launch params.
            XposedHelpers.setIntField(starter, "mPreferredWindowingMode", WINDOWING_MODE_FREEFORM);

            if (LOGGED.add(pkg)) {
                XposedBridge.log(TAG + "forced freeform for " + pkg);
            }
        } catch (Throwable t) {
            // A layout change in a future Android release must not break the
            // rest of the starter; the shell still has its am-based fallback.
            if (LOGGED.add("error")) {
                XposedBridge.log(TAG + "forceFreeform failed: " + t);
            }
        }
    }
}
