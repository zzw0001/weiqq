package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.oasisfeng.nevo.decorators.wechat.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.libxposed.api.XposedInterface;

/** Keeps the native ClawBot entry available in WeChat's forwarding picker. */
public final class WeChatClawBotForward {
    private static final String TAG = "WeChat.ClawBotForward";
    private static final String HEADER = "com.tencent.mm.ui.mvvm.uic.conversation.recent.d0";
    private static final String ENTRANCE_CONFIG =
            "com.tencent.mm.repairer.config.chatbot.RepairerConfigShowWeClawBotEntrance";
    static final String ACTIONS = "key_intent_action_uic_list";
    static final String ENTRY = "KEY_IS_SUPPORT_FORWARD_TO_CLAWBOT";

    private static boolean installed;
    private static volatile boolean ready;

    private WeChatClawBotForward() {}

    record Profile(String headerMethod, String state, String forwardAction, String gateOwner, String gateMethod,
                   String configOwner, String configMethod, String configParameter) {}

    private static final Profile PHONE = new Profile("H7", "lt5.n0", "r90.b0", "om0.p3", "Zj",
            "ud2.d", "Xj", "jf5.e");
    private static final Profile TABLET = new Profile("J7", "fs5.n0", "o80.b0", "jl0.p3", "Wj",
            "rc2.d", "Vj", "ee5.e");

    static Profile profile(String version, long code) {
        return selectBuild(version, code, PHONE, TABLET);
    }

    static <T> T selectBuild(String version, long code, T phone, T tablet) {
        if (!"8.0.80".equals(version)) return null;
        if (code == 3200 || code == 3202) return phone;
        if (code == 3220) return tablet;
        return null;
    }

    record Resolved(Method header, Method activity, Method gate, Method config, Class<?> entranceConfig) {}

    static Resolved resolve(Profile profile, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> header = Class.forName(HEADER, false, loader);
        Method render = WeChatReflect.declaredMethod(header, profile.headerMethod(), void.class, false,
                Class.forName(profile.state(), false, loader), boolean.class);
        Class.forName(profile.forwardAction(), false, loader);
        Class<?> appCompatActivity = Class.forName("androidx.appcompat.app.AppCompatActivity", false, loader);
        Method activity = WeChatReflect.concreteMethod(header, "getActivity", appCompatActivity);
        Method gate = WeChatReflect.declaredMethod(Class.forName(profile.gateOwner(), false, loader),
                profile.gateMethod(), boolean.class, false);
        Class<?> configParameter = Class.forName(profile.configParameter(), false, loader);
        Class<?> entranceConfig = Class.forName(ENTRANCE_CONFIG, false, loader).asSubclass(configParameter);
        Method config = WeChatReflect.declaredMethod(Class.forName(profile.configOwner(), false, loader),
                profile.configMethod(), int.class, false, configParameter, boolean.class);
        return new Resolved(render, activity, gate, config, entranceConfig);
    }

    public static synchronized void install(Context context, ClassLoader loader, BooleanSupplier enabled,
                                            XposedInterface xposed) {
        if (installed || enabled == null || !enabled.getAsBoolean()) return;
        List<XposedInterface.HookHandle> handles = new ArrayList<>(2);
        try {
            WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
            Profile profile = profile(build.versionName, build.versionCode);
            if (profile == null) return;
            Resolved methods = resolve(profile, loader);
            // Keep the config read hookable even if WeChat has inlined it into the visibility gate.
            if (!xposed.deoptimize(methods.gate())) throw new IllegalStateException("ClawBot gate deoptimization failed");
            handles.add(XposedBridge.hook(xposed, methods.header(), chain -> {
                if (ready && enabled.getAsBoolean()) {
                    try {
                        Activity activity = (Activity) methods.activity().invoke(chain.getThisObject());
                        if (restoreEntryFlag(activity == null ? null : activity.getIntent(), profile.forwardAction())
                                && BuildConfig.DEBUG) {
                            Log.d(TAG, "stage=entry_flag_restored");
                        }
                    } catch (Throwable failure) {
                        XposedBridge.rethrowFrameworkError(failure);
                        if (BuildConfig.DEBUG) Log.w(TAG, "stage=entry_flag_failed type=" + failure.getClass().getSimpleName());
                    }
                }
                return chain.proceed();
            }));
            handles.add(XposedBridge.hook(xposed, methods.config(), chain -> {
                Object config = chain.getArg(0);
                if (!ready || config == null || config.getClass() != methods.entranceConfig() || !enabled.getAsBoolean()) {
                    return chain.proceed();
                }
                Object result = chain.proceed();
                if (Integer.valueOf(1).equals(result)) return result;
                if (BuildConfig.DEBUG) Log.d(TAG, "stage=entrance_config_enabled");
                return 1;
            }));
            ready = true;
            installed = true;
            Log.i(TAG, "stage=ready version=" + build.versionName + "/" + build.versionCode);
        } catch (Throwable failure) {
            ready = false;
            installed = false;
            XposedBridge.unhookAll(handles);
            XposedBridge.rethrowFrameworkError(failure);
            Log.w(TAG, "stage=unavailable type=" + failure.getClass().getSimpleName());
        }
    }

    static boolean restoreEntryFlag(Intent intent, String forwardAction) {
        if (intent == null) return false;
        List<String> actions = intent.getStringArrayListExtra(ACTIONS);
        if (actions == null || !actions.contains(forwardAction) || intent.getBooleanExtra(ENTRY, false)) return false;
        intent.putExtra(ENTRY, true);
        return true;
    }
}
