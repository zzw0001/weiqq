package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.sdk.Decorating;
import com.oasisfeng.nevo.sdk.NevoDecoratorService;
import com.oasisfeng.nevo.sdk.NevoDecoratorService.LocalDecorator;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import io.github.imnotify.core.notify.EnhancementRequest;
import io.github.imnotify.core.notify.EnhancementResult;
import io.github.imnotify.core.notify.NotificationEnhancer;

/**
 * Adapter-side NotificationEnhancer that keeps the upstream WeChat decoration sequence:
 * apply -> RemoteInput action serialization rebuild -> beforePost (first avatar / stale snapshot).
 * The common hook only sees EnhancementRequest/EnhancementResult.
 */
final class WeChatNotificationEnhancer implements NotificationEnhancer {
	private static final String TAG = "MainHook";
	private final WeChatDecorator.Local wechat;
	private final boolean cancellationObserved;
	private final boolean notificationEnabled;

	WeChatNotificationEnhancer(WeChatDecorator.Local wechat, boolean cancellationObserved, boolean notificationEnabled) {
		this.wechat = wechat;
		this.cancellationObserved = cancellationObserved;
		this.notificationEnabled = notificationEnabled;
	}

	@Override @NonNull
	public EnhancementResult enhance(@NonNull EnhancementRequest request) {
		try {
			final Notification n = request.notification;
			if (n == null || n.extras == null) return EnhancementResult.passthrough();
			if (n.extras.getBoolean(WeChatDecorator.EXTRA_SUPPRESSED_RECALL)) return EnhancementResult.suppress();
			if (!notificationEnabled) return EnhancementResult.passthrough();
			final Context ctx = NevoDecoratorService.getAppContext();
			if (ctx == null) {
				if (BuildConfig.DEBUG) Log.d(TAG, "NM.notify: application context is not ready; skipping notification");
				return EnhancementResult.passthrough();
			}
			final NotificationManager nm = request.notificationManager;
			final String tag = request.tag;
			final int id = request.id;
			// One transaction with the deferred queue: no newer apply may interleave with beforePost.
			synchronized (wechat) {
				final Decorating outcome = applyLocally(wechat, nm, tag, id, n);
				if (outcome == null) return EnhancementResult.passthrough(); // WeChat group: keep host notification untouched
				if (outcome == Decorating.StopPost) return EnhancementResult.suppress();
				Notification outgoing = n;
				final android.graphics.drawable.Icon originalLargeIcon = n.getLargeIcon();
				// 用 Notification.Builder 重建通知，确保 actions 被正确序列化
				try {
					if (!LocalDecorator.hasSerializedActions(n) && hasFreeFormRemoteInput(n)) {
						Notification rebuilt = Notification.Builder.recoverBuilder(ctx, n).build();
						if (originalLargeIcon != null && rebuilt.getLargeIcon() == null) {
							rebuilt = Notification.Builder.recoverBuilder(ctx, rebuilt)
									.setLargeIcon(originalLargeIcon).build();
						}
						if (hasFreeFormRemoteInput(rebuilt)) {
							LocalDecorator.markActionsSerialized(rebuilt);
							LocalDecorator.replaceCachedNotification(id, n, rebuilt);
							outgoing = rebuilt;
							if (BuildConfig.DEBUG) Log.d(TAG, "Rebuilt notification with RemoteInput");
						}
					}
				} catch (Exception e) {
					Log.w(TAG, "Failed to rebuild: " + e.getMessage());
				}
				if (wechat.beforePost(nm, tag, id, outgoing, cancellationObserved)) return EnhancementResult.suppress();
				return EnhancementResult.replace(outgoing);
			}
		} catch (Throwable failure) {
			com.oasisfeng.nevo.xposed.compat.XposedBridge.rethrowFrameworkError(failure);
			// Any adapter failure leaves the host notification untouched.
			return EnhancementResult.passthrough();
		}
	}

	@Nullable private static Decorating applyLocally(WeChatDecorator.Local local, NotificationManager nm,
			String tag, int id, Notification n) {
		if (XposedHelpers.getAdditionalInstanceField(n, "pre-applied") != null) {
			if (BuildConfig.DEBUG) Log.d(TAG, "skip " + n);
			return Decorating.Unprocessed;
		}
		XposedHelpers.setAdditionalInstanceField(n, "pre-applied", true);
		return local.isDisabled() ? Decorating.Unprocessed : local.applyOrLeaveGroupNative(nm, tag, id, n);
	}

	/** True when the notification carries an inline reply input, i.e. the rebuild workaround is needed. */
	private static boolean hasFreeFormRemoteInput(Notification n) {
		if (n == null) return false;
		final Notification.Action[] actions = n.actions;
		if (actions == null) return false;
		for (final Notification.Action action : actions) {
			if (action == null) continue;
			final android.app.RemoteInput[] inputs = action.getRemoteInputs();
			if (inputs == null) continue;
			for (final android.app.RemoteInput input : inputs)
				if (input != null && input.getAllowFreeFormInput()) return true;
		}
		return false;
	}
}
