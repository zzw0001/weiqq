package io.github.imnotify.adapter.qq;

import android.content.Context;
import android.os.CountDownTimer;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Skips QR login confirmation countdown waits. Verified on 9.2.70/13350:
 * - com.tencent.biz.qrcode.activity.r extends CountDownTimer, holds a QRLoginAuthActivity field and
 *   is constructed with (QRLoginAuthActivity, long millisInFuture, long countDownInterval, String);
 * - DialogUtil.createCountdownDialog(...) takes the countdown length as its first int argument.
 * Constructors are hooked before, forcing the countdown durations to 0 so QQ immediately enables
 * the confirmation button instead of waiting.
 */
final class SkipQrLoginWaitHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private SkipQrLoginWaitHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT);
		final ClassLoader loader = context.classLoader();
		int installed = 0;

		// 1) QRLoginAuthActivity countdown timer subclass.
		try {
			final Class<?> authActivity = Class.forName(
					QQEnhanceProfile.TARGET_QR_LOGIN_AUTH_ACTIVITY, false, loader);
			final Class<?> timerClass = Class.forName(
					QQEnhanceProfile.TARGET_QR_AUTH_COUNTDOWN, false, loader);
			if (timerClass.getSuperclass() != CountDownTimer.class) {
				throw new IllegalStateException("qr_timer_superclass_mismatch");
			}
			boolean hasActivityField = false;
			for (Field field : timerClass.getDeclaredFields()) {
				if (field.getType() == authActivity) {
					hasActivityField = true;
					break;
				}
			}
			if (!hasActivityField) throw new IllegalStateException("qr_timer_activity_field_missing");
			timerClass.getDeclaredMethod("onFinish");
			timerClass.getDeclaredMethod("onTick", long.class);

			Constructor<?> target = null;
			for (Constructor<?> constructor : timerClass.getDeclaredConstructors()) {
				final Class<?>[] params = constructor.getParameterTypes();
				if (params.length == 4 && params[0] == authActivity && params[1] == long.class
						&& params[2] == long.class && params[3] == String.class) {
					target = constructor;
					break;
				}
			}
			if (target == null) throw new NoSuchMethodException("qr_countdown_constructor");
			target.setAccessible(true);
			XposedBridge.hookMethod(target, HookGuard.before(
					QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT, "qr_countdown_ctor",
					context.failures(), param -> {
						if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
						if (param.args == null || param.args.length < 3) return;
						param.args[1] = 0L;
						param.args[2] = 0L;
					}));
			installed++;
		} catch (Throwable failure) {
			context.failures().record(QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT,
					"qr_countdown_ctor", failure);
			Log.w(TAG, "qr_wait anchor_failed anchor=qr_countdown_ctor type="
					+ failure.getClass().getSimpleName());
		}

		// 2) DialogUtil.createCountdownDialog(Context, String, CharSequence, String, String,
		// boolean, int, int, OnClickListener, OnClickListener).
		try {
			final Class<?> dialogUtil = Class.forName(
					QQEnhanceProfile.TARGET_DIALOG_UTIL, false, loader);
			final Method create = dialogUtil.getDeclaredMethod("createCountdownDialog",
					Context.class, String.class, CharSequence.class, String.class, String.class,
					boolean.class, int.class, int.class, View.OnClickListener.class,
					View.OnClickListener.class);
			create.setAccessible(true);
			XposedBridge.hookMethod(create, HookGuard.before(
					QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT, "dialog_countdown",
					context.failures(), param -> {
						if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
						if (param.args == null || param.args.length <= 6) return;
						if (param.args[6] instanceof Integer) param.args[6] = 0;
					}));
			installed++;
		} catch (Throwable failure) {
			context.failures().record(QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT,
					"dialog_countdown", failure);
			Log.w(TAG, "qr_wait anchor_failed anchor=dialog_countdown type="
					+ failure.getClass().getSimpleName());
		}

		if (installed == 0) throw new IllegalStateException("no_qr_wait_anchor_installed");
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT
				+ " anchors=" + installed);
	}
}
