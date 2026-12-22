package io.github.imnotify.adapter.qq;

import android.app.Notification;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.notify.NotificationEnhancer;
import io.github.imnotify.core.notify.StandardConversationExtractor;
import io.github.imnotify.core.render.AppearanceTransform;

/**
 * Presentation hook for QQ enhanced notifications. Collapsed notifications keep the native
 * "[图片]" placeholder; once the image preview is available and the notification is expanded
 * into BigPictureStyle, the placeholder line is hidden so only the picture remains.
 */
final class QQAppearanceTransform implements AppearanceTransform {
	@Override public boolean owned(@NonNull String packageName, @NonNull Notification notification) {
		if (!QQAdapter.QQ_PACKAGE.equals(packageName) || notification.extras == null) return false;
		return notification.extras.getBoolean(NotificationEnhancer.OWNED_EXTRA, false)
				&& QQAdapter.ADAPTER_ID.equals(notification.extras.getString(NotificationEnhancer.ADAPTER_EXTRA));
	}

	@Override @Nullable
	public RemoteViews transform(@NonNull Stage stage, @NonNull Context context,
			@NonNull Notification notification, @NonNull RemoteViews original) {
		if (stage != Stage.EXPANDED_HEADER || notification.extras == null) return original;
		if (notification.extras.getParcelable(Notification.EXTRA_PICTURE) == null) return original;
		if (!StandardConversationExtractor.isImagePlaceholder(
				notification.extras.getCharSequence(Notification.EXTRA_TEXT))) return original;
		try {
			final int textId = context.getResources().getIdentifier("text", "id", "android");
			if (textId == 0) return original;
			RemoteViews result = original.clone();
			result.setViewVisibility(textId, View.GONE);
			return result;
		} catch (Throwable ignored) {
			return original;
		}
	}

	@Override @NonNull public String logTag() {
		return "QQ.Appearance";
	}
}
