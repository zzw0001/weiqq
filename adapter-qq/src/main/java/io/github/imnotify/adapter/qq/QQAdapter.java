package io.github.imnotify.adapter.qq;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.adapter.AdapterDescriptor;
import io.github.imnotify.core.adapter.ImAdapter;
import io.github.imnotify.core.adapter.VersionSupport;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.media.ImageLoadCoordinator;
import io.github.imnotify.core.media.ImagePreviewProvider;
import io.github.imnotify.core.notify.EnhancementRequest;
import io.github.imnotify.core.notify.EnhancementResult;
import io.github.imnotify.core.notify.GenericNotificationEnhancer;
import io.github.imnotify.core.notify.NotificationEnhancer;
import io.github.imnotify.core.notify.StandardConversationExtractor;
import io.github.imnotify.core.reply.DirectReplyHandler;
import io.github.imnotify.core.reply.RemoteInputReplyProxy;

/**
 * QQ integration skeleton.
 *
 * <p>Phase 1 installs only standard-API hooks (Application.onCreate + NotificationManager.notify)
 * and delegates to the shared GenericNotificationEnhancer. It contains no QQ internal class
 * names; QQ-specific reply/media/read hooks stay in QQVersionRegistry TODOs until verified.
 */
public final class QQAdapter implements ImAdapter {
	public static final String ADAPTER_ID = QQVersionSupport.ADAPTER_ID;
	public static final String QQ_PACKAGE = "com.tencent.mobileqq";
	private static final String TAG = "ImNotify.QQ";
	private static final AdapterDescriptor DESCRIPTOR = new AdapterDescriptor(
			ADAPTER_ID, "QQ", Collections.singleton(QQ_PACKAGE), QQ_PACKAGE);

	private final QQVersionSupport versionSupport = new QQVersionSupport();
	private final AtomicBoolean installed = new AtomicBoolean();
	private final AtomicBoolean secondaryInstalled = new AtomicBoolean();
	private volatile AdapterContext adapterContext;
	private volatile NotificationEnhancer enhancer;
	private volatile RemoteInputReplyProxy replyProxy;
	private volatile ImageLoadCoordinator imageCoordinator;

	@Override @NonNull public AdapterDescriptor descriptor() {
		return DESCRIPTOR;
	}

	@Override @NonNull public VersionSupport versionSupport() {
		return versionSupport;
	}

	@Override public void install(@NonNull AdapterContext context) {
		if (!installed.compareAndSet(false, true)) return;
		adapterContext = context;
		if (context.preferences == null
				|| !ModuleSettings.readBoolean(context.preferences, ModuleSettings.KEY_QQ_ENABLED)) {
			if (BuildConfig.DEBUG) Log.d(TAG, "QQ hooks skipped: disabled");
			return;
		}
		try {
			XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						Application app = (Application) param.thisObject;
						Context appContext = app.getApplicationContext();
						if (appContext == null || context.appContext() != null) return;
						context.attachAppContext(appContext);
						installNotifyHook(context, appContext, context.processName);
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "QQ setup failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "QQ Application hook failed type=" + failure.getClass().getSimpleName());
		}
	}

	/**
	 * Probe-only hook for QQ secondary processes: records which process posts notifications.
	 * No notification rewriting or shared-pipeline enhancement is installed here.
	 */
	@Override public void installSecondaryProcess(@NonNull AdapterContext context) {
		if (!secondaryInstalled.compareAndSet(false, true)) return;
		if (context.preferences == null
				|| !ModuleSettings.readBoolean(context.preferences, ModuleSettings.KEY_QQ_ENABLED)) return;
		try {
			XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						Application app = (Application) param.thisObject;
						Context appContext = app.getApplicationContext();
						if (appContext == null || context.appContext() != null) return;
						context.attachAppContext(appContext);
						installProbeOnlyHook(appContext, context.processName);
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "QQ secondary probe setup failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "QQ secondary Application hook failed type=" + failure.getClass().getSimpleName());
		}
	}

	private void installProbeOnlyHook(Context appContext, String processName) {
		try {
			Method notify = XposedHelpers.findMethodExact(NotificationManager.class, "notify",
					String.class, int.class, Notification.class);
			XposedBridge.hookMethod(notify, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					try {
						Notification n = (Notification) param.args[2];
						if (n == null || n.extras == null) return;
						if (n.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)) return;
						if (BuildConfig.DEBUG) {
							Log.i(TAG + ".Probe", QQSignalProbe.describe(n, processName,
									(String) param.args[0], (int) param.args[1]));
						}
					} catch (Throwable failure) {
						Log.w(TAG, "QQ secondary probe failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			if (BuildConfig.DEBUG) Log.i(TAG, "probe_only_ready process=" + processName);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "QQ secondary notify hook unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	private void installNotifyHook(AdapterContext context, Context appContext, String processName) {
		final DirectReplyHandler replyHandler = new QQDirectReplyHandler(context);
		final RemoteInputReplyProxy proxy = new RemoteInputReplyProxy(appContext, ADAPTER_ID, null);
		final ImagePreviewProvider imageProvider = new QQImagePreviewProvider(context);
		final ImageLoadCoordinator coordinator = new ImageLoadCoordinator(imageProvider);
		// The generic path only dispatches through DirectReplyHandler; this callback is not used.
		final StandardConversationExtractor extractor = new StandardConversationExtractor(
				ADAPTER_ID, "我", (conversationId, text, completion) -> completion.onResult(false, "unused"), true);
		final NotificationEnhancer generic = new GenericNotificationEnhancer(
				ADAPTER_ID, extractor, replyHandler, proxy, imageProvider, coordinator);
		this.enhancer = generic;
		this.replyProxy = proxy;
		this.imageCoordinator = coordinator;
		try {
			Method notify = XposedHelpers.findMethodExact(NotificationManager.class, "notify",
					String.class, int.class, Notification.class);
			XposedBridge.hookMethod(notify, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					try {
						Notification n = (Notification) param.args[2];
						if (n == null || n.extras == null) return;
						if (n.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)) return;
						final String tag = (String) param.args[0];
						final int id = (int) param.args[1];
						if (BuildConfig.DEBUG) {
							Log.i(TAG + ".Probe", QQSignalProbe.describe(n, processName, tag, id));
						}
						EnhancementResult result = generic.enhance(new EnhancementRequest(
								appContext, (NotificationManager) param.thisObject, tag, id, n, context.preferences));
						if (result.kind == EnhancementResult.Kind.SUPPRESS) {
							param.setResult(null);
						} else if (result.kind == EnhancementResult.Kind.REPLACE && result.notification != null) {
							param.args[2] = result.notification;
						}
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "QQ notify enhancement failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			if (BuildConfig.DEBUG) Log.i(TAG, "source=generic_notify_hook_ready");
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "QQ notify hook unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	@Override @Nullable public NotificationEnhancer notificationEnhancer(@NonNull AdapterContext context) {
		return enhancer;
	}

	@Override @Nullable public ImagePreviewProvider imagePreviewProvider(@NonNull AdapterContext context) {
		return new QQImagePreviewProvider(context);
	}

	@Override @Nullable public DirectReplyHandler directReplyHandler(@NonNull AdapterContext context) {
		return new QQDirectReplyHandler(context);
	}

	@Override public void uninstall() {
		try {
			if (replyProxy != null) replyProxy.unregister();
			if (imageCoordinator != null) imageCoordinator.shutdown();
		} catch (RuntimeException ignored) {}
	}
}
