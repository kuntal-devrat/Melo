/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.dm;

import com.instagram.common.session.UserSession;

import java.lang.reflect.Method;

import app.morphe.extension.shared.Logger;

/**
 * Applies Instagram's own local seen-marker observer states without enqueuing the network mutation,
 * so chats appear read on this device while read receipts remain blocked.
 */
@SuppressWarnings("unused")
public final class KeepChatsReadLocally {

    private KeepChatsReadLocally() {
    }

    private static String getStoreGetterClassName() {
        return "className";
    }

    private static String getStoreGetterMethodName() {
        return "methodName";
    }

    private static String getStoreClassName() {
        return "className";
    }

    private static String getApplyLifecycleClassName() {
        return "className";
    }

    private static String getApplyLifecycleMethodName() {
        return "methodName";
    }

    public static void markReadLocally(UserSession session, Object seenMutation) {
        if (session == null || seenMutation == null) return;
        try {
            Class<?> storeGetterClass = Class.forName(getStoreGetterClassName());
            Method storeGetter = storeGetterClass.getMethod(
                    getStoreGetterMethodName(), UserSession.class);
            Object store = storeGetter.invoke(null, session);
            if (store == null) return;

            Class<?> storeClass = Class.forName(getStoreClassName());
            Class<?> lifecycleClass = Class.forName(getApplyLifecycleClassName());
            Method applyLifecycle = lifecycleClass.getMethod(
                    getApplyLifecycleMethodName(), seenMutation.getClass(), storeClass, String.class);

            // "queued" triggers DirectThreadStoreImpl.EmM (updates UI listeners / clears unread badge).
            applyLifecycle.invoke(null, seenMutation, store, "queued");
            try {
                // "uploaded" triggers DirectThreadStoreImpl.AVM (commits the local seen marker).
                applyLifecycle.invoke(null, seenMutation, store, "uploaded");
            } catch (Throwable uploadedError) {
                // Roll back the optimistic queued marker so UI doesn't stay read without a committed marker.
                try {
                    applyLifecycle.invoke(null, seenMutation, store, "upload_failed_permanent");
                } catch (Throwable rollbackError) {
                    Logger.printException(() -> "Could not roll back optimistic local read state", rollbackError);
                }
                Logger.printException(() -> "Could not commit local read state", uploadedError);
            }
        } catch (Throwable t) {
            Logger.printException(() -> "Could not mark chat as read locally", t);
        }
    }
}
