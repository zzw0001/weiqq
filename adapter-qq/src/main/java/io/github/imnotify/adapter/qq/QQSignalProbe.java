package io.github.imnotify.adapter.qq;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Read-only capability probe for QQ. It inspects standard Notification fields and reports only
 * metadata: template, channel, category, extra KEY names (never values), action/PendingIntent
 * types, RemoteInput result keys, and which extra keys look image-related (never the path/URL or
 * message text itself).
 */
public final class QQSignalProbe {
	public record Signals(boolean messagingStyle, boolean hasActions, boolean hasFreeFormRemoteInput,
			boolean hasPicture, boolean hasChannel, int extraKeyCount) {}

	private record ActionInfo(String title, String pendingIntentType, String creatorPackage,
			int remoteInputCount, String remoteInputs, boolean hasFreeForm) {}

	private QQSignalProbe() {}

	@NonNull
	public static Signals inspect(@NonNull Notification notification) {
		Bundle extras = notification.extras;
		String template = extras == null ? null : extras.getString(Notification.EXTRA_TEMPLATE);
		boolean messaging = template != null && template.contains("MessagingStyle");
		boolean hasActions = notification.actions != null && notification.actions.length > 0;
		boolean freeForm = false;
		if (notification.actions != null) {
			for (Notification.Action action : notification.actions) {
				if (action == null) continue;
				android.app.RemoteInput[] inputs = action.getRemoteInputs();
				if (inputs == null) continue;
				for (android.app.RemoteInput input : inputs) {
					if (input != null && input.getAllowFreeFormInput()) freeForm = true;
				}
			}
		}
		boolean picture = extras != null && extras.get(Notification.EXTRA_PICTURE) != null;
		return new Signals(messaging, hasActions, freeForm, picture,
				notification.getChannelId() != null, extras == null ? 0 : extras.keySet().size());
	}

	@NonNull
	public static Signals inspect(@NonNull StatusBarNotification sbn) {
		return inspect(sbn.getNotification());
	}

	/**
	 * Produces a single-line structured metadata report for logcat. Sensitive values (message text,
	 * titles, image paths/URLs, tokens) are never included; only extra key names and value kinds.
	 */
	@NonNull
	public static String describe(@NonNull Notification notification, @NonNull String processName,
			@Nullable String tag, int id) {
		final Bundle extras = notification.extras;
		final String template = extras == null ? null : extras.getString(Notification.EXTRA_TEMPLATE);
		final boolean messaging = template != null && template.contains("MessagingStyle");
		final List<ActionInfo> actions = collectActions(notification);
		boolean hasRemoteInput = false;
		boolean hasFreeForm = false;
		for (ActionInfo action : actions) {
			if (action.remoteInputCount > 0) hasRemoteInput = true;
			if (action.hasFreeForm) hasFreeForm = true;
		}
		final boolean hasPicture = extras != null && extras.get(Notification.EXTRA_PICTURE) != null;
		boolean hasLargeIcon = false;
		try { hasLargeIcon = notification.getLargeIcon() != null; } catch (Throwable ignored) {}

		final StringBuilder out = new StringBuilder(640);
		out.append("process=").append(processName)
				.append(" id=").append(id)
				.append(" tag=").append(tag == null ? "null" : safeToken(tag, 32))
				.append(" template=").append(template == null ? "none" : safeToken(template, 96))
				.append(" messagingStyle=").append(messaging)
				.append(" channelId=").append(safeToken(notification.getChannelId(), 64))
				.append(" category=").append(safeToken(notification.category, 64))
				.append(" extraKeyCount=").append(extras == null ? 0 : extras.size())
				.append(" extraKeys=").append(describeExtraKeys(extras))
				.append(" messageCount=").append(messageCount(extras))
				.append(" hasActions=").append(!actions.isEmpty())
				.append(" actionCount=").append(actions.size())
				.append(" hasRemoteInput=").append(hasRemoteInput)
				.append(" hasFreeFormRemoteInput=").append(hasFreeForm)
				.append(" hasPicture=").append(hasPicture)
				.append(" hasLargeIcon=").append(hasLargeIcon)
				.append(" imageFields=").append(describeImageFields(extras, hasLargeIcon))
				.append(" actions=").append(describeActions(actions));
		return out.toString();
	}

	private static List<ActionInfo> collectActions(Notification notification) {
		List<ActionInfo> out = new ArrayList<>();
		if (notification.actions == null) return out;
		int index = 0;
		for (Notification.Action action : notification.actions) {
			index++;
			if (action == null) {
				out.add(new ActionInfo("null", "none", "none", 0, "[]", false));
				continue;
			}
			final String title = action.title == null ? "null" : safeToken(action.title.toString(), 28);
			final PendingIntent pi = action.actionIntent;
			final String piType = pendingIntentType(pi);
			String creator = "none";
			if (pi != null) {
				try { creator = safeToken(pi.getCreatorPackage(), 80); } catch (Throwable ignored) {}
			}
			final RemoteInput[] inputs = action.getRemoteInputs();
			final StringBuilder inputDesc = new StringBuilder("[");
			boolean freeForm = false;
			int inputCount = 0;
			if (inputs != null) {
				for (RemoteInput input : inputs) {
					if (input == null) continue;
					if (inputCount > 0) inputDesc.append(",");
					final boolean allow = input.getAllowFreeFormInput();
					if (allow) freeForm = true;
					int choices = 0;
					try { choices = input.getChoices() == null ? 0 : input.getChoices().length; } catch (Throwable ignored) {}
					inputDesc.append("key=").append(safeToken(input.getResultKey(), 40))
							.append(":freeForm=").append(allow)
							.append(":choices=").append(choices);
					inputCount++;
				}
			}
			inputDesc.append("]");
			out.add(new ActionInfo(title, piType, creator, inputCount, inputDesc.toString(), freeForm));
		}
		return out;
	}

	private static String pendingIntentType(PendingIntent pi) {
		if (pi == null) return "none";
		try {
			if (pi.isActivity()) return "activity";
			if (pi.isBroadcast()) return "broadcast";
			if (pi.isService()) return "service";
		} catch (Throwable ignored) {}
		return "unknown";
	}

	private static String describeActions(List<ActionInfo> actions) {
		if (actions.isEmpty()) return "[]";
		final StringBuilder out = new StringBuilder("[");
		for (int i = 0; i < actions.size(); i++) {
			if (i > 0) out.append(";");
			final ActionInfo a = actions.get(i);
			out.append(i).append(":{title=").append(a.title)
					.append(",pendingIntent=").append(a.pendingIntentType)
					.append(",creator=").append(a.creatorPackage)
					.append(",remoteInputCount=").append(a.remoteInputCount)
					.append(",remoteInputs=").append(a.remoteInputs)
					.append("}");
		}
		return out.append("]").toString();
	}

	private static String describeExtraKeys(Bundle extras) {
		if (extras == null || extras.isEmpty()) return "[]";
		Set<String> keys = new TreeSet<>();
		for (String key : extras.keySet()) if (key != null) keys.add(key);
		final StringBuilder out = new StringBuilder("[");
		boolean first = true;
		for (String key : keys) {
			if (!first) out.append(",");
			first = false;
			out.append(safeToken(key, 80));
		}
		return out.append("]").toString();
	}

	private static String messageCount(Bundle extras) {
		if (extras == null) return "0";
		try {
			Object messages = extras.get(Notification.EXTRA_MESSAGES);
			if (messages instanceof Object[]) {
				return Integer.toString(((Object[]) messages).length);
			}
		} catch (Throwable ignored) {}
		return "n/a";
	}

	private static String describeImageFields(Bundle extras, boolean hasLargeIcon) {
		final StringBuilder out = new StringBuilder("[");
		boolean first = true;
		if (hasLargeIcon) {
			out.append("Notification.largeIcon:Icon");
			first = false;
		}
		if (extras != null) {
			for (String key : new TreeSet<>(extras.keySet())) {
				if (key == null) continue;
				final Object value;
				try { value = extras.get(key); } catch (Throwable failure) { continue; }
				if (value == null) continue;
				final boolean imageKey = isImageLikeKey(key);
				final boolean imageValue = value instanceof Bitmap || value instanceof Icon || value instanceof Uri;
				if (!imageKey && !imageValue) continue;
				if (!first) out.append(",");
				first = false;
				out.append(safeToken(key, 80)).append(":").append(describeValueKind(value));
			}
		}
		return out.append("]").toString();
	}

	private static boolean isImageLikeKey(String key) {
		final String lower = key.toLowerCase(Locale.ROOT);
		return lower.contains("picture") || lower.contains("image") || lower.contains("photo")
				|| lower.contains("icon") || lower.contains("thumb") || lower.contains("avatar")
				|| lower.contains("media") || lower.contains("uri") || lower.contains("url")
				|| lower.contains("path") || lower.contains("file");
	}

	/** Returns only a coarse kind/flag; never returns the actual path, URL or string value. */
	private static String describeValueKind(Object value) {
		if (value instanceof Bitmap) return "Bitmap";
		if (value instanceof Icon) return "Icon";
		if (value instanceof Uri) {
			final Uri uri = (Uri) value;
			return "Uri(scheme=" + safeToken(uri.getScheme(), 16) + ")";
		}
		if (value instanceof byte[]) return "byte[](" + ((byte[]) value).length + ")";
		if (value instanceof String) {
			final String s = (String) value;
			final String lower = s.toLowerCase(Locale.ROOT).trim();
			if (lower.startsWith("http://") || lower.startsWith("https://")) return "String(urlLike)";
			if (lower.startsWith("file://")) return "String(fileUriLike)";
			if (lower.startsWith("content://")) return "String(contentUriLike)";
			if (lower.startsWith("/") || lower.contains("storage/emulated") || lower.contains("/cache/")
					|| lower.contains("\\")) return "String(pathLike)";
			return "String";
		}
		if (value instanceof CharSequence) return "CharSequence";
		if (value instanceof Number) return "Number";
		if (value instanceof Boolean) return "Boolean";
		return value.getClass().getSimpleName();
	}

	private static String safeToken(@Nullable String value, int maxLength) {
		if (value == null || value.isEmpty()) return "none";
		String cleaned = value.replace('\n', ' ').replace('\r', ' ').replace('|', '/').trim();
		if (cleaned.length() > maxLength) cleaned = cleaned.substring(0, maxLength) + "...";
		return cleaned;
	}
}
