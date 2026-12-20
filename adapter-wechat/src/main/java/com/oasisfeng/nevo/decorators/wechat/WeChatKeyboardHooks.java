package com.oasisfeng.nevo.decorators.wechat;

import android.os.Bundle;
import android.util.Log;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.TextView;

import com.oasisfeng.nevo.decorators.wechat.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Prevents WeChat chat editors from hijacking physical-keyboard Enter/Shift+Enter in Pre-IME,
 * returning those key events to the IME so composing confirmation, idle newlines, and Ctrl+Enter
 * IME_ACTION_SEND continue to work as expected.
 */
public final class WeChatKeyboardHooks {
    private static final String TAG = "WeChat.Keyboard";
    static final String MM_EDIT_TEXT_CLASS = "com.tencent.mm.ui.widget.MMEditText";
    static final String MM_CUSTOM_EDIT_TEXT_CLASS = "com.tencent.mm.ui.widget.cedit.api.MMCustomEditText";
    static final String CHAT_FOOTER_CLASS = "com.tencent.mm.pluginsdk.ui.chat.ChatFooter";
    static final String EXTRA_IS_CHAT_EDITOR = "IS_CHAT_EDITOR";
    private static final int MAX_ANCESTOR_DEPTH = 16;
    private static final int DISALLOWED_META_MASK = KeyEvent.META_ALT_MASK
            | KeyEvent.META_META_MASK
            | KeyEvent.META_SYM_ON
            | KeyEvent.META_FUNCTION_ON;

    private static boolean installed;

    private WeChatKeyboardHooks() {}

    public static synchronized void install(ClassLoader loader, BooleanSupplier enabled, String process) {
        if (installed || loader == null || enabled == null || !enabled.getAsBoolean()
                || !WeChatDecorator.WECHAT_PACKAGE.equals(process)) return;
        List<String> readyTargets = new ArrayList<>(2);
        List<String> failures = new ArrayList<>(2);
        installTarget(loader, MM_EDIT_TEXT_CLASS, enabled, readyTargets, failures);
        installTarget(loader, MM_CUSTOM_EDIT_TEXT_CLASS, enabled, readyTargets, failures);
        if (!readyTargets.isEmpty()) {
            installed = true;
            Log.i(TAG, "source=keyboard_hook_ready targets=" + String.join(",", readyTargets)
                    + (failures.isEmpty() ? "" : " skipped=" + String.join(",", failures)));
        } else {
            Log.w(TAG, "source=keyboard_hook_unavailable reasons=" + String.join(",", failures));
        }
    }

    private static void installTarget(ClassLoader loader, String className, BooleanSupplier enabled,
                                      List<String> readyTargets, List<String> failures) {
        try {
            Class<?> target = Class.forName(className, false, loader);
            Method onKeyPreIme = resolveOnKeyPreIme(target);
            Method getInputExtras = TextView.class.isAssignableFrom(target) ? null : resolveGetInputExtras(target);
            XposedBridge.hookMethod(onKeyPreIme, new PreImeBypassHook(enabled, getInputExtras));
            readyTargets.add(target.getSimpleName());
        } catch (Throwable failure) {
            XposedBridge.rethrowFrameworkError(failure);
            failures.add(simpleName(className) + ":" + failure.getClass().getSimpleName());
        }
    }

    static Method resolveOnKeyPreIme(Class<?> target) throws NoSuchMethodException {
        return WeChatReflect.declaredMethod(target, "onKeyPreIme", boolean.class, false, int.class, KeyEvent.class);
    }

    static Method resolveGetInputExtras(Class<?> target) {
        for (Class<?> cursor = target; cursor != null; cursor = cursor.getSuperclass()) {
            try {
                Method method = cursor.getDeclaredMethod("getInputExtras", boolean.class);
                int modifiers = method.getModifiers();
                if (!Modifier.isStatic(modifiers)
                        && !Modifier.isAbstract(modifiers)
                        && method.getReturnType() == Bundle.class) {
                    method.setAccessible(true);
                    return method;
                }
            } catch (NoSuchMethodException ignored) {
                // Continue searching superclasses (e.g. CustomTextView for MMCustomEditText).
            }
        }
        return null;
    }

    static boolean isEnterKeyCode(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    static boolean isPhysicalKeyboardEvent(KeyEvent event) {
        return event != null
                && event.getDeviceId() != KeyCharacterMap.VIRTUAL_KEYBOARD
                && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0;
    }

    static boolean shouldBypassModifiers(int metaState) {
        int normalized = KeyEvent.normalizeMetaState(metaState);
        return (normalized & DISALLOWED_META_MASK) == 0;
    }

    static boolean shouldBypassKeyEvent(int keyCode, KeyEvent event) {
        return isEnterKeyCode(keyCode)
                && isPhysicalKeyboardEvent(event)
                && shouldBypassModifiers(event.getMetaState());
    }

    static boolean isChatEditor(Object view, Method getInputExtrasMethod) {
        if (view == null) return false;
        Bundle extras = readInputExtras(view, getInputExtrasMethod);
        if (extras != null && extras.getBoolean(EXTRA_IS_CHAT_EDITOR, false)) return true;
        return hasChatFooterAncestor(view);
    }

    private static Bundle readInputExtras(Object view, Method getInputExtrasMethod) {
        try {
            if (view instanceof TextView) {
                return ((TextView) view).getInputExtras(false);
            }
            if (getInputExtrasMethod != null) {
                Object result = getInputExtrasMethod.invoke(view, false);
                return result instanceof Bundle ? (Bundle) result : null;
            }
        } catch (Throwable failure) {
            XposedBridge.rethrowFrameworkError(failure);
            if (BuildConfig.DEBUG) Log.d(TAG, "source=input_extras_fallback type=" + failure.getClass().getSimpleName());
        }
        return null;
    }

    static boolean hasChatFooterAncestor(Object view) {
        if (!(view instanceof View)) return false;
        ViewParent parent = ((View) view).getParent();
        for (int depth = 0; parent != null && depth < MAX_ANCESTOR_DEPTH; depth++) {
            if (isInstanceOfClassName(parent, CHAT_FOOTER_CLASS)) return true;
            parent = parent.getParent();
        }
        return false;
    }

    private static boolean isInstanceOfClassName(Object candidate, String className) {
        for (Class<?> cursor = candidate.getClass(); cursor != null; cursor = cursor.getSuperclass()) {
            if (className.equals(cursor.getName())) return true;
        }
        return false;
    }

    private static String simpleName(String className) {
        int dot = className.lastIndexOf('.');
        return dot >= 0 && dot + 1 < className.length() ? className.substring(dot + 1) : className;
    }

    static final class PreImeBypassHook extends XC_MethodHook {
        private final BooleanSupplier enabled;
        private final Method getInputExtrasMethod;

        PreImeBypassHook(BooleanSupplier enabled, Method getInputExtrasMethod) {
            this.enabled = enabled;
            this.getInputExtrasMethod = getInputExtrasMethod;
        }

        @Override protected void beforeHookedMethod(MethodHookParam param) {
            try {
                int keyCode = (int) param.args[0];
                if (!isEnterKeyCode(keyCode)) return;
                KeyEvent event = (KeyEvent) param.args[1];
                boolean eligible = shouldBypassKeyEvent(keyCode, event);
                if (!BuildConfig.DEBUG && !eligible) return;
                boolean featureEnabled = enabled.getAsBoolean();
                if (!BuildConfig.DEBUG && !featureEnabled) return;
                boolean chatEditor = featureEnabled && isChatEditor(param.thisObject, getInputExtrasMethod);
                boolean bypassed = eligible && chatEditor;
                if (bypassed) param.setResult(Boolean.FALSE);
                if (BuildConfig.DEBUG) {
                    logKeyEvent(param.thisObject, keyCode, event, featureEnabled, chatEditor, bypassed);
                }
            } catch (Throwable failure) {
                XposedBridge.rethrowFrameworkError(failure);
                if (BuildConfig.DEBUG) Log.w(TAG, "source=pre_ime_fallback type=" + failure.getClass().getSimpleName());
            }
        }
    }

    private static void logKeyEvent(Object view, int keyCode, KeyEvent event,
                                    boolean featureEnabled, boolean chatEditor, boolean bypassed) {
        String viewClass = view == null ? "null" : view.getClass().getSimpleName();
        int action = event != null ? event.getAction() : -1;
        int repeat = event != null ? event.getRepeatCount() : -1;
        int metaState = event != null ? event.getMetaState() : 0;
        int deviceId = event != null ? event.getDeviceId() : KeyCharacterMap.VIRTUAL_KEYBOARD;
        int flags = event != null ? event.getFlags() : 0;
        Log.d(TAG, "source=pre_ime_enter view=" + viewClass
                + " enabled=" + featureEnabled
                + " chatEditor=" + chatEditor
                + " keyCode=" + keyCode
                + " action=" + action
                + " repeat=" + repeat
                + " metaState=" + metaState
                + " deviceId=" + deviceId
                + " flags=" + flags
                + " bypassed=" + bypassed);
    }
}
