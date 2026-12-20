package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.util.Log;

import com.oasisfeng.nevo.decorators.wechat.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.libxposed.api.XposedInterface;

/** Suppresses companion summaries and preserves forwarded text bodies. */
public final class WeChatClawBotSummary {
    private static final String TAG = "WeChat.ClawBotSummary";
    private static final String APP_MESSAGE = "com.tencent.mm.pluginsdk.model.app.";
    private static final int MERGED_RECORD_TYPE = 19;

    private static boolean installed;

    private WeChatClawBotSummary() {}

    record TextProfile(String format, String byReference, String byMessage, String forwardCallback,
                       String sendManager, String sendMethod, String sendParams, String sendTask,
                       String builder, String buildMethod, String baseMessage, String isText,
                       String direction, String talker, String isGroup) {}

    record Profile(String service, String sendAlongside, String prepareAlongside, String sendSummary,
                   String recordTask, String recordPrepare, String callback, String appContent,
                   String appPolicy, TextProfile text) {}

    private static final TextProfile PHONE_TEXT = new TextProfile(
            "Hj", "Ij", "Jj", "ob6.a", "ru5.d5", "Uj", "w71.s1", "w71.n1",
            "g85.f", "d", "ln.d8", "b3", "D0", "P0", "V4");
    private static final TextProfile TABLET_TEXT = new TextProfile(
            "Ej", "Fj", "Gj", "eb6.a", "lt5.d5", "Rj", "q61.s1", "q61.n1",
            "b75.f", "l", "lm.d8", "Z2", "A0", "O0", "U4");

    private static final Profile PHONE = new Profile("oz.a", "Kj", "Lj", "Mj",
            "kw.u", "C", "ob6.l", "dz0.r", "ms3.p", PHONE_TEXT);
    private static final Profile TABLET = new Profile("ny.a", "Hj", "Ij", "Jj",
            "jv.u", "H", "eb6.l", "xx0.r", "hr3.p", TABLET_TEXT);

    static Profile profile(String version, long code) {
        return WeChatClawBotForward.selectBuild(version, code, PHONE, TABLET);
    }

    record Resolved(Method sendAlongside, Method prepareAlongside, Method sendSummary, Method recordPrepare,
                    Method appSend, Field appRecipient, Field appMessage, Field appType,
                    Method summaryReplacesAppMessage) {
        Route appRoute(Object params) throws ReflectiveOperationException {
            Object message = appMessage.get(params);
            if (message == null) return Route.NATIVE;
            int type = appType.getInt(message);
            return type != MERGED_RECORD_TYPE && !(boolean) summaryReplacesAppMessage.invoke(null, type)
                    ? Route.APP_PAYLOAD : Route.NATIVE;
        }
    }

    static Resolved resolve(Profile profile, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> service = Class.forName(profile.service(), false, loader);
        Class<?> record = Class.forName(profile.recordTask(), false, loader);
        Class<?> callback = Class.forName(profile.callback(), false, loader);
        Class<?> continuation = Class.forName("kotlin.coroutines.Continuation", false, loader);
        Class<?> appLogic = Class.forName(APP_MESSAGE + "k0", false, loader);
        Class<?> params = Class.forName(APP_MESSAGE + "s0", false, loader);
        Class<?> content = Class.forName(profile.appContent(), false, loader);
        Class<?> appPolicy = Class.forName(profile.appPolicy(), false, loader);
        return new Resolved(
                WeChatReflect.declaredMethod(service, profile.sendAlongside(), void.class, false,
                        String.class, String.class, String.class, long.class),
                WeChatReflect.declaredMethod(service, profile.prepareAlongside(), boolean.class, false,
                        String.class, String.class, long.class, String.class, long.class),
                WeChatReflect.declaredMethod(service, profile.sendSummary(), boolean.class, false,
                        String.class, String.class, long.class, String.class),
                WeChatReflect.declaredMethod(record, profile.recordPrepare(), Object.class, false, callback, continuation),
                WeChatReflect.declaredMethod(appLogic, "W", boolean.class, true, params),
                WeChatReflect.declaredField(params, "b", String.class),
                WeChatReflect.declaredField(params, "a", content),
                WeChatReflect.declaredField(content, "i", int.class),
                WeChatReflect.declaredMethod(appPolicy, "c", boolean.class, true, int.class));
    }

    record TextResolved(Method format, Method byReference, Method byMessage, Method multiForward,
                        Method send, Method build, Field recipient, Method isText, Method content,
                        Method direction, Method talker, Method isGroup, Method forwardBody) {
        String replacement(Route route, Object message) throws ReflectiveOperationException {
            if ((route != Route.TEXT_SOURCE && route != Route.TEXT_PREPARED)
                    || message == null || !(boolean) isText.invoke(message)) return null;
            // Let the native sender fall back to the body it already prepared.
            if (route == Route.TEXT_PREPARED) return "";
            String body = (String) content.invoke(message);
            int sender = (int) direction.invoke(message);
            boolean group = (boolean) isGroup.invoke(null, talker.invoke(message));
            return (String) forwardBody.invoke(null, body, sender, group);
        }
    }

    static TextResolved resolveText(Profile profile, ClassLoader loader) throws ReflectiveOperationException {
        TextProfile text = profile.text();
        Class<?> service = Class.forName(profile.service(), false, loader);
        Class<?> message = Class.forName("com.tencent.mm.storage.f9", false, loader);
        Class<?> contact = Class.forName("com.tencent.mm.storage.z3", false, loader);
        Class<?> appCompat = Class.forName("androidx.appcompat.app.AppCompatActivity", false, loader);
        Class<?> forward = Class.forName("com.tencent.mm.ui.chatting.f5", false, loader);
        Class<?> callback = Class.forName(text.forwardCallback(), false, loader);
        Class<?> sendManager = Class.forName(text.sendManager(), false, loader);
        Class<?> sendParams = Class.forName(text.sendParams(), false, loader);
        Class<?> sendTask = Class.forName(text.sendTask(), false, loader);
        Class<?> builder = Class.forName(text.builder(), false, loader);
        Class<?> baseMessage = Class.forName(text.baseMessage(), false, loader);
        Class<?> editMode = Class.forName("com.tencent.mm.ui.chatting.n3", false, loader);
        return new TextResolved(
                WeChatReflect.declaredMethod(service, text.format(), String.class, false, message),
                WeChatReflect.declaredMethod(service, text.byReference(), String.class, false,
                        String.class, String.class, long.class),
                WeChatReflect.declaredMethod(service, text.byMessage(), String.class, false, String.class, message),
                WeChatReflect.declaredMethod(forward, "a", void.class, false, appCompat, String.class, List.class,
                        String.class, boolean.class, contact, boolean.class, String.class, callback),
                WeChatReflect.declaredMethod(sendManager, text.sendMethod(), void.class, false,
                        String.class, String.class, int.class, int.class, long.class,
                        String.class, String.class, String.class, String.class),
                WeChatReflect.declaredMethod(builder, text.buildMethod(), sendTask, false, sendParams),
                WeChatReflect.declaredField(sendParams, "b", String.class),
                WeChatReflect.declaredMethod(message, text.isText(), boolean.class, false),
                WeChatReflect.declaredMethod(message, "j", String.class, false),
                WeChatReflect.declaredMethod(baseMessage, text.direction(), int.class, false),
                WeChatReflect.declaredMethod(baseMessage, text.talker(), String.class, false),
                WeChatReflect.declaredMethod(contact, text.isGroup(), boolean.class, true, String.class),
                WeChatReflect.declaredMethod(editMode, "a", String.class, true, String.class, int.class, boolean.class));
    }

    public static synchronized void install(Context context, ClassLoader loader, BooleanSupplier enabled,
                                            XposedInterface xposed) {
        if (installed || enabled == null || !enabled.getAsBoolean()) return;
        Scope scope = new Scope(enabled);
        List<XposedInterface.HookHandle> handles = new ArrayList<>(4);
        Profile profile = null;
        boolean summaryReady = false;
        try {
            WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
            profile = profile(build.versionName, build.versionCode);
            if (profile == null) return;
            Resolved methods = resolve(profile, loader);
            for (Method caller : new Method[]{ methods.prepareAlongside(), methods.recordPrepare(), methods.appSend() }) {
                if (!xposed.deoptimize(caller)) throw new IllegalStateException("ClawBot summary caller deoptimization failed");
            }
            handles.add(XposedBridge.hook(xposed, methods.recordPrepare(), chain -> {
                if (!scope.isSummaryActive()) return chain.proceed();
                return scope.withRoute(Route.RECORD, chain::proceed);
            }));
            handles.add(XposedBridge.hook(xposed, methods.appSend(), chain -> {
                Object params = chain.getArg(0);
                if (params == null || !scope.isSummaryActive()) return chain.proceed();
                return scope.withAppSend(methods, params, chain::proceed);
            }));
            handles.add(XposedBridge.hook(xposed, methods.sendAlongside(), chain -> {
                if (!scope.skipAlongside((String) chain.getArg(0))) return chain.proceed();
                if (BuildConfig.DEBUG) Log.d(TAG, "stage=companion_skipped path=media");
                return null;
            }));
            handles.add(XposedBridge.hook(xposed, methods.sendSummary(), chain -> {
                if (!scope.skipAppSummary((String) chain.getArg(0))) return chain.proceed();
                if (BuildConfig.DEBUG) Log.d(TAG, "stage=companion_skipped path=app_message");
                return false;
            }));
            scope.ready = true;
            installed = true;
            summaryReady = true;
            Log.i(TAG, "stage=ready version=" + build.versionName + "/" + build.versionCode);
        } catch (Throwable failure) {
            scope.ready = false;
            installed = false;
            XposedBridge.unhookAll(handles);
            XposedBridge.rethrowFrameworkError(failure);
            Log.w(TAG, "stage=unavailable type=" + failure.getClass().getSimpleName());
        }
        if (summaryReady) installText(profile, loader, scope, xposed);
    }

    private static void installText(Profile profile, ClassLoader loader, Scope scope, XposedInterface xposed) {
        List<XposedInterface.HookHandle> handles = new ArrayList<>(4);
        try {
            TextResolved methods = resolveText(profile, loader);
            for (Method caller : new Method[]{ methods.byReference(), methods.byMessage(), methods.multiForward(),
                    methods.send() }) {
                if (!xposed.deoptimize(caller)) throw new IllegalStateException("ClawBot text caller deoptimization failed");
            }
            handles.add(XposedBridge.hook(xposed, methods.multiForward(), chain ->
                    scope.withText((String) chain.getArg(3), Route.TEXT_SOURCE, chain::proceed)));
            handles.add(XposedBridge.hook(xposed, methods.send(), chain ->
                    scope.withText((String) chain.getArg(0), Route.TEXT_PREPARED, chain::proceed)));
            handles.add(XposedBridge.hook(xposed, methods.build(), chain -> {
                if (!scope.isTextActive()) return chain.proceed();
                String recipient;
                try {
                    Object params = chain.getArg(0);
                    recipient = params == null ? null : (String) methods.recipient().get(params);
                } catch (Throwable failure) {
                    XposedBridge.rethrowFrameworkError(failure);
                    if (BuildConfig.DEBUG) Log.w(TAG, "stage=text_build_failed type=" + failure.getClass().getSimpleName());
                    return chain.proceed();
                }
                return scope.withText(recipient, Route.TEXT_PREPARED, chain::proceed);
            }));
            handles.add(XposedBridge.hook(xposed, methods.format(), chain -> {
                Route textRoute = scope.textRoute();
                if (textRoute == Route.NATIVE) return chain.proceed();
                String body = null;
                try {
                    body = methods.replacement(textRoute, chain.getArg(0));
                } catch (Throwable failure) {
                    XposedBridge.rethrowFrameworkError(failure);
                    if (BuildConfig.DEBUG) Log.w(TAG, "stage=text_format_failed type=" + failure.getClass().getSimpleName());
                    return chain.proceed();
                }
                if (body == null) return chain.proceed();
                if (BuildConfig.DEBUG) Log.d(TAG, "stage=original_text");
                return body;
            }));
            scope.textReady = true;
            Log.i(TAG, "stage=text_ready");
        } catch (Throwable failure) {
            scope.textReady = false;
            XposedBridge.unhookAll(handles);
            XposedBridge.rethrowFrameworkError(failure);
            Log.w(TAG, "stage=text_unavailable type=" + failure.getClass().getSimpleName());
        }
    }

    enum Route { NATIVE, RECORD, APP_PAYLOAD, TEXT_SOURCE, TEXT_PREPARED }

    @FunctionalInterface
    interface SendOperation {
        Object run() throws Throwable;
    }

    static final class Scope {
        private final ThreadLocal<Route> route = new ThreadLocal<>();
        private final BooleanSupplier enabled;
        volatile boolean ready;
        volatile boolean textReady;

        Scope(BooleanSupplier enabled) {
            this.enabled = enabled;
        }

        boolean isSummaryActive() {
            return ready && enabled.getAsBoolean();
        }

        boolean isTextActive() {
            return textReady && enabled.getAsBoolean();
        }

        boolean appliesText(String recipient) {
            return textReady && isClawBot(recipient) && enabled.getAsBoolean();
        }

        Object withRoute(Route next, SendOperation send) throws Throwable {
            Route previous = route.get();
            route.set(previous == Route.RECORD ? previous : next);
            try {
                return send.run();
            } finally {
                if (previous == null) route.remove();
                else route.set(previous);
            }
        }

        Object withText(String recipient, Route textRoute, SendOperation send) throws Throwable {
            if (appliesText(recipient)) return withRoute(textRoute, send);
            return textRoute() != Route.NATIVE ? withRoute(Route.NATIVE, send) : send.run();
        }

        Object withAppSend(Resolved methods, Object params, SendOperation send) throws Throwable {
            if (params == null || !isSummaryActive()) return send.run();
            Route appRoute;
            try {
                if (!isClawBot((String) methods.appRecipient().get(params))) return send.run();
                appRoute = methods.appRoute(params);
            } catch (Throwable failure) {
                XposedBridge.rethrowFrameworkError(failure);
                if (BuildConfig.DEBUG) Log.w(TAG, "stage=app_send_failed type=" + failure.getClass().getSimpleName());
                return send.run();
            }
            return withRoute(appRoute, send);
        }

        Route textRoute() {
            if (!textReady) return Route.NATIVE;
            Route current = route.get();
            return current == Route.TEXT_SOURCE || current == Route.TEXT_PREPARED ? current : Route.NATIVE;
        }

        boolean skipAlongside(String recipient) {
            return route.get() != Route.RECORD && applies(recipient);
        }

        boolean skipAppSummary(String recipient) {
            return route.get() == Route.APP_PAYLOAD && applies(recipient);
        }

        private boolean applies(String recipient) {
            return ready && isClawBot(recipient) && enabled.getAsBoolean();
        }

        private static boolean isClawBot(String recipient) {
            return recipient != null && recipient.endsWith("@weclaw");
        }
    }
}
