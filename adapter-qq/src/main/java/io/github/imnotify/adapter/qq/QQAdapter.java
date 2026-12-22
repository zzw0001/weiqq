package io.github.imnotify.adapter.qq;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.adapter.AdapterDescriptor;
import io.github.imnotify.core.adapter.BuildId;
import io.github.imnotify.core.adapter.Capability;
import io.github.imnotify.core.adapter.Feature;
import io.github.imnotify.core.adapter.ImAdapter;
import io.github.imnotify.core.adapter.VersionSupport;
import io.github.imnotify.core.bridge.HostRestart;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.media.ImageLoadCoordinator;
import io.github.imnotify.core.media.ImagePreviewProvider;
import io.github.imnotify.core.notify.ConversationExtractor;
import io.github.imnotify.core.notify.EnhancementRequest;
import io.github.imnotify.core.notify.EnhancementResult;
import io.github.imnotify.core.notify.GenericNotificationEnhancer;
import io.github.imnotify.core.notify.NotificationEnhancer;
import io.github.imnotify.core.notify.StandardConversationExtractor;
import io.github.imnotify.core.reply.DirectReplyHandler;
import io.github.imnotify.core.reply.RemoteInputReplyProxy;

/**
 * QQ integration.
 *
 * <p>Standard path: Application.onCreate + NotificationManager.notify + GenericNotificationEnhancer.
 * QQ 9.2.70 (13350) additionally enables internal text direct reply: target metadata
 * (peerUid/chatType) is captured from QQ's notification pipeline and dispatch uses
 * IMsgSendHelper.sendText(peerUid, chatType, content). Internal hooks are gated by the exact
 * version registry entry; unknown builds stay on the generic fallback only.
 */
public final class QQAdapter implements ImAdapter {
	public static final String ADAPTER_ID = QQVersionSupport.ADAPTER_ID;
	public static final String QQ_PACKAGE = "com.tencent.mobileqq";
	private static final String TAG = "ImNotify.QQ";
	private static final AdapterDescriptor DESCRIPTOR = new AdapterDescriptor(
			ADAPTER_ID, "QQ", Collections.singleton(QQ_PACKAGE), QQ_PACKAGE);

	private final QQVersionSupport versionSupport = new QQVersionSupport();
	private final AtomicBoolean installed = new AtomicBoolean();
	private final AtomicBoolean restartHookInstalled = new AtomicBoolean();
	private final AtomicBoolean secondaryInstalled = new AtomicBoolean();
	private final AtomicBoolean targetHooksInstalled = new AtomicBoolean();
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
		installRestartHook(context);
		if (context.preferences == null
				|| !ModuleSettings.readBoolean(context.preferences, ModuleSettings.KEY_QQ_ENABLED)) {
			if (BuildConfig.DEBUG) Log.d(TAG, "QQ hooks skipped: disabled");
			return;
		}
		try {
			io.github.imnotify.core.render.AppearanceHooks.install(
					() -> ModuleSettings.readBoolean(context.preferences, ModuleSettings.KEY_QQ_ENABLED),
					context.processName, QQAdapter::deoptimize, new QQAppearanceTransform());
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "appearance_hooks_unavailable type=" + failure.getClass().getSimpleName());
		}
		try {
			XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						Application app = (Application) param.thisObject;
						Context appContext = app.getApplicationContext();
						if (appContext == null || context.appContext() != null) return;
						context.attachAppContext(appContext);
						HostRestart.install(appContext);
						try {
							QQEnhanceHooks.install(context);
						} catch (Throwable failure) {
							XposedBridge.rethrowFrameworkError(failure);
							Log.w(TAG, "QQ enhance setup failed type=" + failure.getClass().getSimpleName());
						}
						BuildId build = null;
						boolean directReplySupported = false;
						boolean imageSupported = false;
						try {
							build = BuildId.of(appContext, QQ_PACKAGE);
							directReplySupported = versionSupport.capability(Feature.DIRECT_REPLY, build) == Capability.EXACT;
							imageSupported = versionSupport.capability(Feature.IMAGE_PREVIEW, build) == Capability.EXACT
									|| versionSupport.capability(Feature.NORMAL_IMAGE_FETCH, build) == Capability.EXACT;
						} catch (Throwable ignored) {}
						installNotifyHook(context, appContext, context.processName, build,
								directReplySupported, imageSupported);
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
	private static boolean deoptimize(java.lang.reflect.Executable method) {
		try {
			return XposedBridge.getXposedInterface().deoptimize(method);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			return false;
		}
	}

	private void installRestartHook(@NonNull AdapterContext context) {
		if (!restartHookInstalled.compareAndSet(false, true)) return;
		try {
			XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						Application app = (Application) param.thisObject;
						Context appContext = app.getApplicationContext() != null
								? app.getApplicationContext() : app;
						HostRestart.install(appContext);
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "restart_hook_failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "restart_hook_install_failed type=" + failure.getClass().getSimpleName());
		}
	}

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
						HostRestart.install(appContext);
						try {
							QQEnhanceHooks.install(context);
						} catch (Throwable failure) {
							XposedBridge.rethrowFrameworkError(failure);
							Log.w(TAG, "QQ secondary enhance setup failed type=" + failure.getClass().getSimpleName());
						}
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

	/**
	 * Pre-notify hooks that correlate QQ's NT conversation metadata with the notification id/tag:
	 * - MsgNotificationElementBuilder / NotificationElementBuilder constructors and
	 *   NotificationFacade.G/H carry MsgNotifyItem / RecentContactInfo (peerUid, chatType, peerUin);
	 * - QQNotificationManager.notify/notifyUseTag carry the notifyId/fromUin/uinType bundle.
	 * No message content is recorded.
	 */
	private void installTargetHooks(AdapterContext context) {
		final ClassLoader loader = context.classLoader;
		try {
			final Class<?> qnm = Class.forName("com.tencent.commonsdk.util.notification.QQNotificationManager", false, loader);
			final Method notify = qnm.getDeclaredMethod("notify", String.class, Notification.class, Bundle.class);
			notify.setAccessible(true);
			XposedBridge.hookMethod(notify, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					try {
						final Bundle bundle = param.args.length > 2 && param.args[2] instanceof Bundle ? (Bundle) param.args[2] : null;
						if (bundle == null) return;
						final Notification n = param.args[1] instanceof Notification ? (Notification) param.args[1] : null;
						QQNotificationTargetStore.bindNotification(null,
								bundle.getInt("param_notifyid", -1),
								bundle.getString("param_fromuin", ""),
								bundle.getInt("param_uinType", -1),
								n == null ? null : n.getChannelId());
					} catch (Throwable failure) {
						Log.w(TAG, "qq target bind (notify) failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			final Method notifyUseTag = qnm.getDeclaredMethod("notifyUseTag", String.class, String.class, Notification.class, Bundle.class);
			notifyUseTag.setAccessible(true);
			XposedBridge.hookMethod(notifyUseTag, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					try {
						final Bundle bundle = param.args.length > 3 && param.args[3] instanceof Bundle ? (Bundle) param.args[3] : null;
						if (bundle == null) return;
						final String tag = param.args[1] instanceof String ? (String) param.args[1] : null;
						final Notification n = param.args[2] instanceof Notification ? (Notification) param.args[2] : null;
						QQNotificationTargetStore.bindNotification(tag,
								bundle.getInt("param_notifyid", -1),
								bundle.getString("param_fromuin", ""),
								bundle.getInt("param_uinType", -1),
								n == null ? null : n.getChannelId());
					} catch (Throwable failure) {
						Log.w(TAG, "qq target bind (notifyUseTag) failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			Log.i(TAG, "qq_target_hooks installed=QQNotificationManager");
		} catch (Throwable failure) {
			Log.w(TAG, "qq_target_hooks QQNotificationManager unavailable type=" + failure.getClass().getSimpleName());
		}
		try {
			final Class<?> facade = Class.forName("com.tencent.qqnt.notification.NotificationFacade", false, loader);
			for (Method method : facade.getDeclaredMethods()) {
				final String name = method.getName();
				final Class<?>[] params = method.getParameterTypes();
				final boolean isG = "G".equals(name) && params.length == 3
						&& params[1].getName().equals("com.tencent.qqnt.kernel.nativeinterface.MsgNotifyItem")
						&& params[2] == boolean.class;
				final boolean isH = "H".equals(name) && params.length == 4
						&& params[1].getName().equals("com.tencent.qqnt.kernel.nativeinterface.RecentContactInfo");
				if (!isG && !isH) continue;
				method.setAccessible(true);
				XposedBridge.hookMethod(method, new XC_MethodHook() {
					@Override protected void beforeHookedMethod(MethodHookParam param) {
						if (param.args.length < 2) return;
						if (isG) QQNotificationTargetStore.recordMsgNotifyItem(param.args[1]);
						else QQNotificationTargetStore.recordRecentContact(param.args[1]);
					}
				});
			}
			Log.i(TAG, "qq_target_hooks installed=NotificationFacade.G/H");
		} catch (Throwable failure) {
			Log.w(TAG, "qq_target_hooks NotificationFacade unavailable type=" + failure.getClass().getSimpleName());
		}
		try {
			final Class<?> msgBuilder = Class.forName("com.tencent.qqnt.notification.struct.MsgNotificationElementBuilder", false, loader);
			XposedBridge.hookAllConstructors(msgBuilder, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (param.args == null) return;
					for (Object arg : param.args) {
						if (arg != null && arg.getClass().getName().equals("com.tencent.qqnt.kernel.nativeinterface.MsgNotifyItem")) {
							QQNotificationTargetStore.recordMsgNotifyItem(arg);
							return;
						}
					}
				}
			});
			Log.i(TAG, "qq_target_hooks installed=MsgNotificationElementBuilder.<init>");
		} catch (Throwable failure) {
			Log.w(TAG, "qq_target_hooks MsgNotificationElementBuilder unavailable type=" + failure.getClass().getSimpleName());
		}
		try {
			final Class<?> notifBuilder = Class.forName("com.tencent.qqnt.notification.struct.NotificationElementBuilder", false, loader);
			XposedBridge.hookAllConstructors(notifBuilder, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (param.args == null) return;
					for (Object arg : param.args) {
						if (arg != null && arg.getClass().getName().equals("com.tencent.qqnt.kernel.nativeinterface.RecentContactInfo")) {
							QQNotificationTargetStore.recordRecentContact(arg);
							return;
						}
					}
				}
			});
			Log.i(TAG, "qq_target_hooks installed=NotificationElementBuilder.<init>");
		} catch (Throwable failure) {
			Log.w(TAG, "qq_target_hooks NotificationElementBuilder unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	private static String callerFrames() {
		final StringBuilder out = new StringBuilder();
		int count = 0;
		for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
			final String cls = frame.getClassName();
			if (cls.equals(QQAdapter.class.getName()) || cls.equals(Thread.class.getName())) continue;
			if (!cls.startsWith("com.tencent") && !cls.startsWith("android.app.NotificationManager")) continue;
			if (count++ > 0) out.append(" <- ");
			out.append(cls).append('.').append(frame.getMethodName());
			if (count >= 12) break;
		}
		return out.toString();
	}

	private void installNotifyHook(AdapterContext context, Context appContext, String processName,
			BuildId build, boolean directReplySupported, boolean imageSupported) {
		final DirectReplyHandler replyHandler = new QQDirectReplyHandler(context);
		final Handler mainHandler = new Handler(Looper.getMainLooper());
		final RemoteInputReplyProxy proxy = new RemoteInputReplyProxy(appContext, ADAPTER_ID,
				(notificationId, tag, generation, conversationId, messageId, text, dispatched) -> {
					if (!dispatched) return;
					// Keep this notification as the latest record and clear older notifications from the
					// same conversation.
					mainHandler.postDelayed(() -> dismissStaleConversationNotifications(
							appContext, mainHandler, notificationId, tag, conversationId), 50L);
				});

		final QQMediaProfile mediaProfile = (directReplySupported || imageSupported) && build != null
				? QQMediaProfile.forVersion(build.versionName, build.versionCode) : null;
		final QQKernelBridge kernelBridge = mediaProfile != null
				? new QQKernelBridge(context.classLoader, mediaProfile) : null;
		final boolean bridgeReady = kernelBridge != null && kernelBridge.isAvailable();
		final boolean imageReady = imageSupported && bridgeReady;

		final ImagePreviewProvider imageProvider = imageReady
				? new QQImagePreviewProvider(context, appContext, kernelBridge, mediaProfile)
				: new QQImagePreviewProvider(context);
		final ImageLoadCoordinator coordinator = new ImageLoadCoordinator(imageProvider);
		final ConversationExtractor extractor;
		if (directReplySupported || imageReady) {
			if (targetHooksInstalled.compareAndSet(false, true)) installTargetHooks(context);
			extractor = new QQConversationExtractor(kernelBridge);
		} else {
			extractor = new StandardConversationExtractor(
					ADAPTER_ID, "我", (conversationId, text, completion) -> completion.onResult(false, "unused"), true);
		}
		if (BuildConfig.DEBUG) {
			Log.i(TAG, "capability direct_reply=" + (directReplySupported ? "exact" : "generic")
					+ " image=" + (imageReady ? "ready" : "off"));
		}
		final QQAvatarProvider avatarProvider = QQAvatarProvider.create(context.classLoader);
		if (BuildConfig.DEBUG) {
			Log.i(TAG, "avatar_provider=" + (avatarProvider != null));
		}
		final NotificationEnhancer generic = new GenericNotificationEnhancer(
				ADAPTER_ID, extractor, replyHandler, proxy, imageProvider, coordinator, avatarProvider);
		cleanupStaleOwnedNotifications(appContext, mainHandler);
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
							Log.i(TAG + ".Probe", "caller=" + callerFrames());
						}
						EnhancementResult result = generic.enhance(new EnhancementRequest(
								appContext, (NotificationManager) param.thisObject, tag, id, n, context.preferences));
						if (result.kind == EnhancementResult.Kind.SUPPRESS) {
							param.setResult(null);
						} else if (result.kind == EnhancementResult.Kind.REPLACE && result.notification != null) {
							param.args[2] = result.notification;
							final String conversationId = result.notification.extras == null ? null
									: result.notification.extras.getString(
											NotificationEnhancer.CONVERSATION_EXTRA);
							if (conversationId != null) {
								mainHandler.postDelayed(() -> dismissStaleConversationNotifications(
										appContext, mainHandler, id, tag, conversationId), 100L);
							}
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

	// Android 15 adds FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY (0x10000) to a notification after a
	// direct reply. While present, NotificationManagerService rejects app-initiated cancel() calls.
	// Reposting a copy with the flag cleared replaces that state, then cancel() succeeds.
	private static final int FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY = 0x10000;

	private static void dismissOwnedNotification(@NonNull Context context, @NonNull Handler handler,
			int notificationId, @Nullable String tag, long generation, int attempt) {
		try {
			final NotificationManager manager = context.getSystemService(NotificationManager.class);
			if (manager == null) return;
			final StatusBarNotification match = findOwnedNotification(manager, notificationId, tag,
					generation);
			if (match == null) return;
			final Notification active = match.getNotification();
			if (active == null) return;
			if ((active.flags & FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY) == 0) {
				manager.cancel(tag, notificationId);
				Log.i(TAG, "reply_notification_dismissed id=" + notificationId);
				return;
			}
			if (attempt >= 5) {
				Log.w(TAG, "reply_notification_dismiss_deferred id=" + notificationId);
				return;
			}
			final Notification copy = copyNotification(active);
			copy.flags &= ~FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY;
			copy.flags |= Notification.FLAG_ONLY_ALERT_ONCE;
			copy.actions = null;
			manager.notify(tag, notificationId, copy);
			Log.i(TAG, "reply_notification_retry id=" + notificationId + " attempt=" + attempt);
			final long delay = 80L + attempt * 80L;
			handler.postDelayed(() -> dismissOwnedNotification(context, handler, notificationId, tag,
					generation, attempt + 1), delay);
		} catch (Throwable failure) {
			Log.w(TAG, "reply_notification_dismiss_failed type="
					+ failure.getClass().getSimpleName());
		}
	}

	@NonNull private static Notification copyNotification(@NonNull Notification source) {
		final Parcel parcel = Parcel.obtain();
		try {
			source.writeToParcel(parcel, 0);
			parcel.setDataPosition(0);
			return Notification.CREATOR.createFromParcel(parcel);
		} finally {
			parcel.recycle();
		}
	}

	@Nullable private static StatusBarNotification findOwnedNotification(
			@NonNull NotificationManager manager, int notificationId, @Nullable String tag,
			long generation) {
		for (StatusBarNotification sbn : manager.getActiveNotifications()) {
			if (sbn.getId() != notificationId || !Objects.equals(tag, sbn.getTag())) continue;
			final Notification active = sbn.getNotification();
			if (active == null || active.extras == null) return null;
			if (!active.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)) return null;
			if (generation >= 0 && active.extras.getLong(NotificationEnhancer.GENERATION_EXTRA, 0)
					!= generation) return null;
			return sbn;
		}
		return null;
	}

	/** Clears every older owned notification in a conversation, keeping keepId/keepTag. */
	private static void dismissStaleConversationNotifications(@NonNull Context context,
			@NonNull Handler handler, int keepId, @Nullable String keepTag,
			@NonNull String conversationId) {
		try {
			final NotificationManager manager = context.getSystemService(NotificationManager.class);
			if (manager == null) return;
			for (StatusBarNotification sbn : manager.getActiveNotifications()) {
				if (sbn.getId() == keepId && Objects.equals(keepTag, sbn.getTag())) continue;
				final Notification active = sbn.getNotification();
				if (active == null || active.extras == null
						|| !active.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)) continue;
				final String conversation = active.extras.getString(
						NotificationEnhancer.CONVERSATION_EXTRA);
				if (!conversationId.equals(conversation)) continue;
				final long generation = active.extras.getLong(NotificationEnhancer.GENERATION_EXTRA, 0);
				dismissOwnedNotification(context, handler, sbn.getId(), sbn.getTag(), generation, 0);
			}
		} catch (Throwable failure) {
			Log.w(TAG, "stale_notification_cleanup_failed type="
					+ failure.getClass().getSimpleName());
		}
	}

	/**
	 * Keeps the newest owned notification per conversation and clears older/stuck ones. On
	 * Android 15 notifications that were directly replied to carry FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY
	 * and must be updated with the flag cleared before cancel() is accepted.
	 */
	private static void cleanupStaleOwnedNotifications(@NonNull Context context,
			@NonNull Handler handler) {
		try {
			final NotificationManager manager = context.getSystemService(NotificationManager.class);
			if (manager == null) return;
			final StatusBarNotification[] activeList = manager.getActiveNotifications();
			final Map<String, StatusBarNotification> newest = new HashMap<>();
			for (StatusBarNotification sbn : activeList) {
				final Notification active = sbn.getNotification();
				if (active == null || active.extras == null
						|| !active.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)) continue;
				final String conversation = active.extras.getString(
						NotificationEnhancer.CONVERSATION_EXTRA);
				if (conversation != null && conversation.startsWith("qq|2|")) {
					final long generation = active.extras.getLong(NotificationEnhancer.GENERATION_EXTRA, 0);
					dismissOwnedNotification(context, handler, sbn.getId(), sbn.getTag(), generation, 0);
					continue;
				}
				if (conversation == null || conversation.isEmpty()) {
					if ((active.flags & FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY) != 0) {
						dismissOwnedNotification(context, handler, sbn.getId(), sbn.getTag(), -1L, 0);
					}
					continue;
				}
				final StatusBarNotification existing = newest.get(conversation);
				if (existing == null || active.when > existing.getNotification().when) {
					newest.put(conversation, sbn);
				}
			}
			for (StatusBarNotification sbn : activeList) {
				final Notification active = sbn.getNotification();
				if (active == null || active.extras == null
						|| !active.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)) continue;
				final String conversation = active.extras.getString(
						NotificationEnhancer.CONVERSATION_EXTRA);
				if (conversation == null || conversation.isEmpty()
						|| conversation.startsWith("qq|2|")) continue;
				final StatusBarNotification keep = newest.get(conversation);
				if (keep == null || (keep.getId() == sbn.getId()
						&& Objects.equals(keep.getTag(), sbn.getTag()))) continue;
				final long generation = active.extras.getLong(NotificationEnhancer.GENERATION_EXTRA, 0);
				dismissOwnedNotification(context, handler, sbn.getId(), sbn.getTag(), generation, 0);
			}
		} catch (Throwable failure) {
			Log.w(TAG, "stale_notification_cleanup_failed type="
					+ failure.getClass().getSimpleName());
		}
	}

	@Override @Nullable public ImagePreviewProvider imagePreviewProvider(@NonNull AdapterContext context) {
		try {
			final Context appContext = context.appContext();
			if (appContext != null) {
				final BuildId build = BuildId.of(appContext, QQ_PACKAGE);
				final QQMediaProfile mediaProfile = QQMediaProfile.forVersion(build.versionName, build.versionCode);
				if (mediaProfile != null) {
					final QQKernelBridge bridge = new QQKernelBridge(context.classLoader, mediaProfile);
					return new QQImagePreviewProvider(context, appContext, bridge, mediaProfile);
				}
			}
		} catch (Throwable ignored) {}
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
