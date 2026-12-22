package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.content.Context;
import android.util.Log;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import io.github.imnotify.core.notify.NotificationEnhancer;
import io.github.imnotify.core.notify.StandardConversationExtractor;
import io.github.imnotify.core.render.AppearanceHookProfile;
import io.github.imnotify.core.render.AppearanceTransform;

/**
 * Plugs WeChat's migrated RemoteViews decisions into the shared framework appearance hooks.
 * All layout/resource rules remain in adapter-wechat; core only owns the hook entry points.
 */
final class WeChatAppearanceTransform implements AppearanceTransform {
	private static final String TAG = "WeChat.Appearance";

	@Override public boolean owned(@NonNull String packageName, @NonNull Notification notification) {
		return WeChatNotificationAppearance.owned(packageName, notification) || isQqOwned(packageName, notification);
	}

	private static boolean isQqOwned(@NonNull String packageName, @NonNull Notification notification) {
		if (!"com.tencent.mobileqq".equals(packageName) || notification.extras == null) return false;
		return notification.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)
				&& "qq".equals(notification.extras.getString(NotificationEnhancer.ADAPTER_EXTRA));
	}

	private static boolean isQqOwned(@NonNull Notification notification) {
		return notification.extras != null
				&& notification.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)
				&& "qq".equals(notification.extras.getString(NotificationEnhancer.ADAPTER_EXTRA));
	}

	@Override public void applyAvatar(@NonNull AppearanceHookProfile.Avatar profile, @NonNull Object style,
			@NonNull Notification notification) throws Throwable {
		if (isQqOwned(notification)) return;
		WeChatNotificationAppearance.useNativeAvatar(profile, style, notification);
	}

	@Override public void prepareExpandedHeader() throws Throwable {
		ImagePreviewPresentation.imageCapabilities();
	}

	@Override @Nullable
	public RemoteViews transform(@NonNull Stage stage, @NonNull Context context,
			@NonNull Notification notification, @NonNull RemoteViews original) throws Throwable {
		if (isQqOwned(notification)) {
			// QQ image messages: keep the native [??] placeholder while collapsed, hide the
			// duplicate text line once expanded BigPictureStyle shows the actual picture.
			if (stage == Stage.EXPANDED_HEADER && notification.extras != null
					&& notification.extras.getParcelable(Notification.EXTRA_PICTURE) != null
					&& StandardConversationExtractor.isImagePlaceholder(
							notification.extras.getCharSequence(Notification.EXTRA_TEXT))) {
				try {
					final int textId = context.getResources().getIdentifier("text", "id", "android");
					if (textId != 0) {
						RemoteViews result = original.clone();
						result.setViewVisibility(textId, View.GONE);
						return result;
					}
				} catch (Throwable ignored) {}
			}
			return original;
		}
		switch (stage) {
			case COLLAPSED_HEADER:
				return WeChatNotificationAppearance.hideCollapsedAppName(original, context.getResources());
			case COMPACT_HEADS_UP:
				RemoteViews compact = WeChatNotificationAppearance.privateCompactHeadsUp(
						original, context.getResources(), notification);
				if (BuildConfig.DEBUG) Log.i(TAG, "source=compact_render changed=" + (compact != original)
						+ " layoutId=" + original.getLayoutId()
						+ " messaging=" + WeChatNotificationAppearance.isMessaging(notification)
						+ " stored=" + notification.extras.getBoolean(NotificationMessages.STORED));
				return compact;
			case EXPANDED_HEADER:
				if (!WeChatNotificationAppearance.isMessaging(notification)) return original;
				try {
					RemoteViews withImage = WeChatNotificationAppearance.withImagePreview(original,
							context.getResources(), ImagePreviewPresentation.moduleApplicationInfo(context), notification);
					if (BuildConfig.DEBUG && ImagePreviewLoader.isPreview(notification)) {
						Log.i(TAG, "source=image_render_result viewChanged=" + (withImage != original));
					}
					return withImage;
				} catch (Throwable failure) {
					// Keep the original MessagingStyle text ([图片]); never try another rendering interface.
					XposedBridge.rethrowFrameworkError(failure);
					Log.w(TAG, "source=message_image type=" + failure.getClass().getSimpleName());
					return original;
				}
			default:
				return original;
		}
	}

	@Override @NonNull public String logTag() {
		return TAG;
	}
}
