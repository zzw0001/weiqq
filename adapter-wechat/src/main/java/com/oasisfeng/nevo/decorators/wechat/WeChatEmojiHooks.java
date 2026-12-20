package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.libxposed.api.XposedInterface;

/** Keep Unicode emoji before WeChat replaces them with localized names or a generic marker. */
public final class WeChatEmojiHooks {
    private static final String TAG = "WeChat.Emoji";
    private static boolean installed;

    private record Profile(String versionName, long[] verifiedCodes, String messageClass) {
        boolean supports(long code) {
            for (long verified : verifiedCodes) if (verified == code) return true;
            return false;
        }
    }

    private static final List<Profile> PROFILES = List.of(
            new Profile("8.0.80", new long[]{3200, 3202, 3220}, "com.tencent.mm.storage.f9"),
            new Profile("8.0.79", new long[]{3182, 3183, 3200}, "com.tencent.mm.storage.e9"));

    private WeChatEmojiHooks() {}

    private static Profile profileFor(String versionName) {
        if (versionName == null) return null;
        for (Profile profile : PROFILES) if (profile.versionName.equals(versionName)) return profile;
        return null;
    }

    static boolean supports(String versionName, long versionCode) {
        Profile profile = profileFor(versionName);
        return profile != null && profile.supports(versionCode);
    }

    /** The candidate is accepted only after both methods have been checked in full. */
    static boolean selectCandidate(WeChatProfileSelector.BuildId build, WeChatProfileSelector selector,
                                   WeChatProfileSelector.Cache cache, Class<?> emoji, Class<?> notifications,
                                   Class<?> message) {
        return resolveCandidate(build, selector, cache, emoji, notifications, message) != null;
    }

    private static Method[] resolveCandidate(WeChatProfileSelector.BuildId build, WeChatProfileSelector selector,
                                             WeChatProfileSelector.Cache cache, Class<?> emoji, Class<?> notifications,
                                             Class<?> message) {
        Profile profile = profileFor(build.versionName);
        if (profile == null) return null;
        // Probe the descriptor for this version name once, including for an unknown code.
        long candidateCode = profile.supports(build.versionCode) ? build.versionCode : profile.verifiedCodes[0];
        String label = profile.versionName + "/" + candidateCode;
        WeChatProfileSelector.Candidate<String> candidate = new WeChatProfileSelector.Candidate<>(
                "emoji-" + label, profile.versionName, candidateCode, label);
        AtomicReference<Method[]> resolved = new AtomicReference<>();
        boolean matched = selector.select("emoji", build, Collections.singletonList(candidate), ignored -> {
            resolved.set(resolve(emoji, notifications, message));
            return true;
        }, cache).profile != null;
        if (!matched) return null;
        try {
            Method[] cached = resolved.get();
            return cached != null ? cached : resolve(emoji, notifications, message);
        } catch (NoSuchMethodException unavailable) {
            return null;
        }
    }

    private static Method[] resolve(Class<?> emoji, Class<?> notifications, Class<?> message)
            throws NoSuchMethodException {
        return new Method[] {
                WeChatReflect.declaredMethod(emoji, "d", String.class, false, String.class),
                WeChatReflect.declaredMethod(notifications, "a", void.class, false, message, long.class,
                        boolean.class, boolean.class, String.class, int.class, String.class, String.class,
                        Intent.class, boolean.class)
        };
    }

    public static synchronized void install(Context context, ClassLoader loader, BooleanSupplier enabled,
                                            Predicate<Executable> deoptimize, WeChatProfileSelector selector,
                                            WeChatProfileSelector.Cache cache) {
        if (installed || enabled == null || !enabled.getAsBoolean()) return;
        List<XposedInterface.HookHandle> handles = new ArrayList<>(2);
        NotificationScope scope = new NotificationScope();
        try {
            WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
            Profile profile = profileFor(build.versionName);
            if (profile == null) {
                Log.i(TAG, "source=emoji_hook_unavailable reason=unsupported_version");
                return;
            }
            Class<?> emoji = Class.forName("com.tencent.mm.smiley.g", false, loader);
            Class<?> notifications = Class.forName("com.tencent.mm.booter.notification.m0", false, loader);
            Class<?> message = Class.forName(profile.messageClass, false, loader);
            Method[] methods = resolveCandidate(build, selector, cache, emoji, notifications, message);
            if (methods == null) {
                Log.i(TAG, "source=emoji_hook_unavailable reason=signature_no_match version="
                        + build.versionName + "/" + build.versionCode);
                return;
            }
            Method conversion = methods[0], notificationBuilder = methods[1];
            // The verified direct caller can otherwise retain an inlined copy of the conversion.
            if (!deoptimize.test(notificationBuilder)) throw new IllegalStateException("Notification deoptimization failed");
            handles.add(XposedBridge.hookMethod(conversion, new PreserveEmoji(scope, enabled)));
            handles.add(XposedBridge.hookMethod(notificationBuilder, scope));
            scope.ready = true;
            installed = true;
            Log.i(TAG, "source=emoji_hook_ready version=" + build.versionName + " code=" + build.versionCode
                    + " match=" + (profile.supports(build.versionCode) ? "exact" : "experimental"));
        } catch (Throwable failure) {
            scope.ready = false;
            installed = false;
            // Any partially installed callbacks stay inert even if the framework rejects removal.
            XposedBridge.unhookAll(handles);
            XposedBridge.rethrowFrameworkError(failure);
            Log.w(TAG, "source=emoji_hook_unavailable type=" + failure.getClass().getSimpleName());
        }
    }

    /** The bridge runs AFTER even when the original builder throws. Nested calls keep their scope. */
    static final class NotificationScope extends XC_MethodHook {
        private final ThreadLocal<Integer> depth = new ThreadLocal<>();
        volatile boolean ready;

        @Override protected void beforeHookedMethod(MethodHookParam param) {
            Integer current = depth.get();
            depth.set(current == null ? 1 : current + 1);
        }

        @Override protected void afterHookedMethod(MethodHookParam param) {
            Integer current = depth.get();
            if (current == null || current <= 1) depth.remove();
            else depth.set(current - 1);
        }

        boolean active() {
            Integer current = depth.get();
            return ready && current != null && current > 0;
        }
    }

    static final class PreserveEmoji extends XC_MethodHook {
        private final NotificationScope scope;
        private final BooleanSupplier enabled;

        PreserveEmoji(NotificationScope scope, BooleanSupplier enabled) {
            this.scope = scope;
            this.enabled = enabled;
        }

        @Override protected void beforeHookedMethod(MethodHookParam param) {
            if (scope.active() && enabled.getAsBoolean()) param.setResult(param.args[0]);
        }
    }
}
