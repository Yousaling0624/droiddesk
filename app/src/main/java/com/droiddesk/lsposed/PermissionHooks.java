package com.droiddesk.lsposed;

import android.content.pm.PackageManager;
import android.os.Binder;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Relaxes ActivityTaskManager / ActivityManager permission checks for
 * DroidDesk's UID only. Everything else keeps the normal check result.
 */
final class PermissionHooks {

    private static final String TAG = "DroidDeskHooks: ";
    private static final String TRUSTED_PACKAGE = "com.droiddesk";

    private static final Set<String> ALLOWED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "android.permission.MANAGE_ACTIVITY_TASKS",
            "android.permission.MANAGE_ACTIVITY_STACKS",
            "android.permission.REORDER_TASKS",
            "android.permission.REMOVE_TASKS",
            "android.permission.GET_TASKS",
            "android.permission.REAL_GET_TASKS",
            "android.permission.GET_TOP_ACTIVITY_INFO",
            "android.permission.START_TASKS_FROM_RECENTS",
            "android.permission.INTERNAL_SYSTEM_WINDOW",
            "android.permission.STATUS_BAR",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.STOP_APP_SWITCHES",
            "android.permission.SET_ACTIVITY_WATCHER",
            "android.permission.FORCE_BACK"
    )));

    /** Positive UID cache; a package install/UID reuse is rare on one device. */
    private static final ConcurrentHashMap<Integer, Boolean> TRUSTED_UID = new ConcurrentHashMap<>();

    private PermissionHooks() {}

    static void install(ClassLoader cl) {
        hookEnforceTaskPermission(cl);
        hookAtmsCheckPermission(cl);
        hookAmsCheckComponentPermission(cl);
        XposedBridge.log(TAG + "permission hooks installed for " + TRUSTED_PACKAGE);
    }

    private static void hookEnforceTaskPermission(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.server.wm.ActivityTaskManagerService", cl,
                    "enforceTaskPermission", String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (isTrustedUid(Binder.getCallingUid())) {
                                param.setResult(null);
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "enforceTaskPermission hook failed: " + t);
        }
    }

    private static void hookAtmsCheckPermission(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.server.wm.ActivityTaskManagerService", cl,
                    "checkPermission", String.class, int.class, int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            String permission = (String) param.args[0];
                            int uid = (Integer) param.args[2];
                            if (isAllowed(permission, uid)) {
                                param.setResult(PackageManager.PERMISSION_GRANTED);
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "ATMS.checkPermission hook failed: " + t);
        }
    }

    private static void hookAmsCheckComponentPermission(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.server.am.ActivityManagerService", cl,
                    "checkComponentPermission", String.class, int.class, int.class,
                    int.class, boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            String permission = (String) param.args[0];
                            int uid = (Integer) param.args[2];
                            if (isAllowed(permission, uid)) {
                                param.setResult(PackageManager.PERMISSION_GRANTED);
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "AMS.checkComponentPermission hook failed: " + t);
        }
    }

    private static boolean isAllowed(String permission, int uid) {
        return permission != null && ALLOWED.contains(permission) && isTrustedUid(uid);
    }

    private static boolean isTrustedUid(int uid) {
        if (uid < 0) return false;
        Boolean cached = TRUSTED_UID.get(uid);
        if (cached != null) return cached;
        boolean trusted = false;
        try {
            Class<?> appGlobals = Class.forName("android.app.AppGlobals");
            Object pm = appGlobals.getMethod("getPackageManager").invoke(null);
            String[] packages = (String[]) pm.getClass()
                    .getMethod("getPackagesForUid", int.class)
                    .invoke(pm, uid);
            if (packages != null) {
                for (String p : packages) {
                    if (TRUSTED_PACKAGE.equals(p)) {
                        trusted = true;
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "uid lookup failed for " + uid + ": " + t);
        }
        if (trusted) TRUSTED_UID.put(uid, true);
        return trusted;
    }
}
