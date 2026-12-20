package com.oasisfeng.nevo.decorators.wechat;

import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import com.oasisfeng.nevo.decorators.wechat.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Owns WeChat reply profile resolution, car-mode gate bypass hooks, and synthetic reply dispatch. */
public final class WeChatReplyRuntime {
	private static final String TAG = "WeChat.Reply";
	private static final long PENDING_REPLY_TTL_MS = 30_000L;

	private record PendingReply(String text, long setAt) {}

	private static volatile Class<?> sMMAutoMessageReplyReceiverClass;
	private static volatile WeChatReplyProfile.Resolved sReplyProfile;
	/** Gate callbacks are inert until the whole batch has been installed. */
	private static final WeChatReplyProfile.GateBatch sCarModeGates = new WeChatReplyProfile.GateBatch();
	private static final AtomicReference<PendingReply> sPendingReply = new AtomicReference<>();

	private WeChatReplyRuntime() {}

	private static void logReply(String stage, String detail) {
		logReply(stage, detail, false);
	}

	private static void logReply(String stage, String detail, boolean persistent) {
		if (!persistent && !BuildConfig.DEBUG) return;
		String message = "NX_REPLY stage=" + stage + (detail == null || detail.isEmpty() ? "" : " " + detail);
		Log.d(TAG, message);
		if (persistent) XposedBridge.log(message);
	}

	/**
	 * Resolves the reply profile once for the installed WeChat build, hooks the auto-reply
	 * receiver, and installs the car-mode gate bypass and RemoteInput fallback hooks.
	 */
	public static void install(Context context, ClassLoader wechatLoader,
			WeChatProfileSelector selector, WeChatProfileSelector.Cache cache) {
		WeChatReplyProfile.Resolved resolved = resolveReplyProfile(context, wechatLoader, selector, cache);
		if (resolved != null) hookAutoReplyReceiver(resolved);
		// Install the car-mode gate bypass before WeChat builds its notifications, so WeChat
		// itself creates the car conversation with the reply PendingIntent carrying key_username.
		hookCarModeBypass(resolved);
	}

	private static WeChatReplyProfile.Resolved resolveReplyProfile(Context context, ClassLoader wechatLoader,
			WeChatProfileSelector selector, WeChatProfileSelector.Cache cache) {
		if (context == null || selector == null) return null;
		try {
			final WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
			final Map<String, WeChatReplyProfile.Resolved> resolvedCandidates = new HashMap<>();
			final WeChatProfileSelector.Selection<WeChatReplyProfile> selected =
					selector.select("reply", build, WeChatReplyProfile.candidates(), profile -> {
						WeChatReplyProfile.Resolved result = profile.resolve(wechatLoader, build.versionName, build.versionCode);
						resolvedCandidates.put(profile.label, result);
						return result.isUsable();
					}, cache);
			if (selected.profile == null) {
				sReplyProfile = null;
				logReply("profile_rejected", "match=" + selected.kind.name().toLowerCase(Locale.ROOT)
						+ " version=" + build.versionName + "/" + build.versionCode, true);
				return null;
			}
			final WeChatReplyProfile.Resolved resolved = resolvedCandidates.containsKey(selected.profile.label)
					? resolvedCandidates.get(selected.profile.label)
					: selected.profile.resolve(wechatLoader, build.versionName, build.versionCode);
			if (resolved == null || !resolved.isUsable()) {
				sReplyProfile = null;
				logReply("profile_rejected", "match=" + selected.kind.name().toLowerCase(Locale.ROOT)
						+ (resolved == null ? " version=" + build.versionName + "/" + build.versionCode : " " + resolved.describe()),
						true);
				return null;
			}
			sReplyProfile = resolved;
			logReply("profile_ready",
					"match=" + selected.kind.name().toLowerCase(Locale.ROOT) + " " + resolved.describe(), true);
			return resolved;
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			sReplyProfile = null;
			logReply("profile_resolution_failed", Log.getStackTraceString(e), true);
			return null;
		}
	}

	public static boolean isSyntheticReplyAvailable() {
		final WeChatReplyProfile.Resolved resolved = sReplyProfile;
		return resolved != null && resolved.isUsable()
				&& sMMAutoMessageReplyReceiverClass == resolved.receiverClass
				&& sCarModeGates.ready();
	}

	/** Arms the single-use synthetic reply text. */
	public static void rememberPendingReply(String text) {
		sPendingReply.set(text == null ? null : new PendingReply(text, SystemClock.elapsedRealtime()));
	}

	private static boolean isSyntheticReplyIntent(Object candidate) {
		return candidate instanceof Intent && WeChatReplyProfile.REPLY_ACTION.equals(((Intent) candidate).getAction());
	}

	/** Consumes the armed synthetic reply text at most once before TTL expiry. */
	public static String takePendingReplyText() {
		final PendingReply pending = sPendingReply.getAndSet(null);
		if (pending == null || pending.text() == null) return null;
		if (SystemClock.elapsedRealtime() - pending.setAt() > PENDING_REPLY_TTL_MS) return null;
		return pending.text();
	}

	/**
	 * Consumes the armed text exactly once, and only for the synthetic reply intent we
	 * dispatched ourselves, so an unrelated RemoteInput lookup can never pick it up.
	 */
	static String takePendingReplyText(Object intentArgument) {
		if (!isSyntheticReplyIntent(intentArgument)) return null;
		return takePendingReplyText();
	}

	public static boolean invokeMMAutoReply(Context context, String talker, CharSequence replyText) {
		if (context == null || talker == null || talker.isEmpty() || replyText == null || replyText.length() == 0) {
			logReply("synthetic_unavailable", "reason=invalid_arguments", true);
			return false;
		}
		Intent intent = new Intent(WeChatReplyProfile.REPLY_ACTION)
				.setPackage(WeChatDecorator.WECHAT_PACKAGE)
				.putExtra(WeChatReplyProfile.USERNAME_EXTRA, talker)
				.putExtra("reply_content", replyText.toString());
		return invokeMMAutoReply(context, intent);
	}

	public static boolean invokeMMAutoReply(Context context, Intent intent) {
		final WeChatReplyProfile.Resolved resolved = sReplyProfile;
		if (resolved == null || !resolved.isUsable()) {
			// Without a validated car-mode gate the receiver returns at
			// "not open car mode" and the reply is lost silently.
			logReply("synthetic_unavailable", "reason=profile_unusable version="
					+ (resolved == null ? "unknown" : resolved.versionName), true);
			return false;
		}
		if (sMMAutoMessageReplyReceiverClass != resolved.receiverClass) {
			logReply("synthetic_unavailable", "reason=receiver_not_hooked", true);
			return false;
		}
		if (!sCarModeGates.ready()) {
			logReply("synthetic_unavailable", "reason=gates_not_ready", true);
			return false;
		}
		try {
			final String replyText = intent.getStringExtra("reply_content");
			final int notifId = intent.getIntExtra("notification_id", -1);
			if (replyText != null) {
				// Single-use fallback, consumed only by the intent dispatched below.
				rememberPendingReply(replyText);
				logReply("synthetic_prepare", "notificationId=" + notifId + " inputLength=" + replyText.length());

				RemoteInput[] remoteInputs = new RemoteInput[] {
						new RemoteInput.Builder(WeChatReplyProfile.RESULT_KEY)
								.setAllowFreeFormInput(true)
								.build()
				};
				Bundle remoteInputResults = new Bundle();
				remoteInputResults.putCharSequence(WeChatReplyProfile.RESULT_KEY, replyText);
				RemoteInput.addResultsToIntent(remoteInputs, intent, remoteInputResults);
				logReply("synthetic_remote_input_attached", "resultKey=" + WeChatReplyProfile.RESULT_KEY);
			}

			Object instance = sMMAutoMessageReplyReceiverClass.getDeclaredConstructor().newInstance();
			Method onReceive = sMMAutoMessageReplyReceiverClass.getMethod("onReceive", Context.class, Intent.class);
			onReceive.invoke(instance, context, intent);
			logReply("synthetic_dispatch_complete", "receiver=" + sMMAutoMessageReplyReceiverClass.getName());
			return true;
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			logReply("synthetic_dispatch_failed", Log.getStackTraceString(e), true);
			return false;
		}
	}

	private static void hookAutoReplyReceiver(WeChatReplyProfile.Resolved resolved) {
		try {
			final Class<?> receiverClass = resolved.receiverClass;
			if (BuildConfig.DEBUG) Log.d(TAG, "hookAutoReplyReceiver: found class " + receiverClass);
			XposedHelpers.findAndHookMethod(receiverClass, "onReceive", Context.class, Intent.class, new XC_MethodHook() {
				@Override
				protected void beforeHookedMethod(MethodHookParam param) {
					if (!BuildConfig.DEBUG) return;
					try {
						Intent intent = (Intent) param.args[1];
						Bundle riResults = RemoteInput.getResultsFromIntent(intent);
						logReply("wechat_receiver_enter", "remoteInputKeys=" + (riResults == null ? "none" : riResults.keySet()));
						logReply("wechat_receiver_action", "action=" + intent.getAction());
						if (intent.getExtras() != null) {
							logReply("wechat_receiver_extras", "keys=" + intent.getExtras().keySet());
						}
					} catch (Throwable e) {
						XposedBridge.rethrowFrameworkError(e);
						logReply("wechat_receiver_remote_input_failed", Log.getStackTraceString(e));
					}
				}
				@Override
				protected void afterHookedMethod(MethodHookParam param) {
					logReply("wechat_receiver_complete", "throwable=" + (param.getThrowable() != null));
					if (param.getThrowable() != null) {
						logReply("wechat_receiver_exception", Log.getStackTraceString(param.getThrowable()), true);
					}
				}
			});
			sMMAutoMessageReplyReceiverClass = receiverClass;
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			XposedBridge.log("hookAutoReplyReceiver failed: " + e.getMessage());
		}
	}

	private static void injectPendingReplyResult(XC_MethodHook.MethodHookParam param, String stage, boolean logExisting) {
		Bundle result = (Bundle) param.getResult();
		if (logExisting) logReply("helper_result", "keys=" + (result == null ? "none" : result.keySet()));
		if (result != null || param.args.length == 0) return;
		final String replyText = takePendingReplyText(param.args[0]);
		if (replyText == null) return;
		result = new Bundle();
		result.putCharSequence(WeChatReplyProfile.RESULT_KEY, replyText);
		param.setResult(result);
		logReply(stage, "resultKey=" + WeChatReplyProfile.RESULT_KEY + " inputLength=" + replyText.length());
	}

	private static void hookCarModeBypass(WeChatReplyProfile.Resolved resolved) {
		try {
			if (resolved == null || !resolved.isUsable()) {
				logReply("car_mode_bypass_skipped", "reason=profile_unusable");
				return;
			}
			if (!hookAutoLogicMethods(resolved.gateClass, resolved.gateMethods)) {
				logReply("car_mode_bypass_skipped", "reason=gate_install_failed", true);
				return;
			}
			logReply("car_mode_bypass_ready", "class=" + resolved.gateClass.getName() + " methods=" + resolved.gateMethods, true);

			try {
				final Class<?> remoteInputHelper = resolved.helperClass;
				if (remoteInputHelper != null) {
					XposedHelpers.findAndHookMethod(remoteInputHelper, "b", Intent.class, new XC_MethodHook() {
						@Override
						protected void afterHookedMethod(MethodHookParam param) {
							injectPendingReplyResult(param, "helper_result_injected", true);
						}
					});
					if (BuildConfig.DEBUG) Log.d(TAG, "RemoteInputHelper.b() hook added");
				}
			} catch (Throwable e) {
				XposedBridge.rethrowFrameworkError(e);
				XposedBridge.log("hookCarModeBypass: RemoteInputHelper hook failed: " + e.getMessage());
			}

			try {
				XposedHelpers.findAndHookMethod(RemoteInput.class, "getResultsFromIntent", Intent.class, new XC_MethodHook() {
					@Override
					protected void afterHookedMethod(MethodHookParam param) {
						injectPendingReplyResult(param, "platform_result_injected", false);
					}
				});
				if (BuildConfig.DEBUG) Log.d(TAG, "RemoteInput.getResultsFromIntent hook added");
			} catch (Throwable e) {
				XposedBridge.rethrowFrameworkError(e);
				XposedBridge.log("hookCarModeBypass: failed to hook RemoteInput: " + e.getMessage());
			}
			if (BuildConfig.DEBUG) Log.d(TAG, "car mode bypass hooks added");
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			XposedBridge.log("hookCarModeBypass: failed: " + e.getMessage());
		}
	}

	private static synchronized boolean hookAutoLogicMethods(final Class<?> autoLogicClass,
			List<String> bypassMethods) {
		if (BuildConfig.DEBUG) Log.d(TAG, "hooking " + autoLogicClass.getName() + " " + bypassMethods);
		boolean ready = sCarModeGates.install(bypassMethods, (methodName, callback) -> {
			Method method = XposedHelpers.findMethodExact(autoLogicClass, methodName);
			var handle = XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!callback.active()) return;
					param.setResult(true);
					if (BuildConfig.DEBUG) Log.d(TAG, "Bypassed " + autoLogicClass.getSimpleName() + "." + methodName + "() -> true");
				}
			});
			return handle::unhook;
		});
		if (!ready && sCarModeGates.failure() != null) {
			XposedBridge.rethrowFrameworkError(sCarModeGates.failure());
			logReply("car_mode_gate_install_failed", "type=" + sCarModeGates.failure().getClass().getSimpleName(), true);
		}
		return ready;
	}
}
