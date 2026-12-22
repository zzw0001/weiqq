package io.github.imnotify.core.notify;

import android.app.Notification;
import android.app.NotificationManager;
import androidx.core.app.Person;
import androidx.core.graphics.drawable.IconCompat;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.media.ImageLoadCoordinator;
import io.github.imnotify.core.media.ImagePreviewProvider;
import io.github.imnotify.core.media.ImageRequest;
import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.reply.DirectReplyHandler;
import io.github.imnotify.core.reply.NotificationActions;
import io.github.imnotify.core.reply.RemoteInputReplyProxy;

/**
 * Shared notification rebuild pipeline. It only consumes the normalized conversation model,
 * an adapter DirectReplyHandler and an adapter ImagePreviewProvider. No host-internal classes
 * are referenced here; unsupported builds still get a useful, conservative enhancement.
 */
public final class GenericNotificationEnhancer implements NotificationEnhancer {
	private static final int TARGET_IMAGE_WIDTH = 1024;
	private static final int TARGET_IMAGE_HEIGHT = 768;
	private static final String REPLY_ACTION_FALLBACK_LABEL = "回复";

	private final String appId;
	private final ConversationExtractor extractor;
	@Nullable private final DirectReplyHandler replyHandler;
	@Nullable private final RemoteInputReplyProxy replyProxy;
	@Nullable private final ImagePreviewProvider imageProvider;
	@Nullable private final ImageLoadCoordinator imageCoordinator;
	@Nullable private final ConversationAvatarProvider avatarProvider;
	@Nullable private final VoiceTranscriptionProvider voiceProvider;
	private static final int MAX_TRANSCRIPT_LENGTH = 4000;
	private static final String VOICE_TRANSCRIPT_ID_EXTRA = "io.github.imnotify.voice_transcript_id";
	private static final String VOICE_TRANSCRIPT_TEXT_EXTRA = "io.github.imnotify.voice_transcript_text";
	private final Handler mainHandler = new Handler(Looper.getMainLooper());
	private final AtomicLong generations = new AtomicLong();

	public GenericNotificationEnhancer(@NonNull String appId, @NonNull ConversationExtractor extractor,
			@Nullable DirectReplyHandler replyHandler, @Nullable RemoteInputReplyProxy replyProxy,
			@Nullable ImagePreviewProvider imageProvider, @Nullable ImageLoadCoordinator imageCoordinator) {
		this(appId, extractor, replyHandler, replyProxy, imageProvider, imageCoordinator, null);
	}

	public GenericNotificationEnhancer(@NonNull String appId, @NonNull ConversationExtractor extractor,
			@Nullable DirectReplyHandler replyHandler, @Nullable RemoteInputReplyProxy replyProxy,
			@Nullable ImagePreviewProvider imageProvider, @Nullable ImageLoadCoordinator imageCoordinator,
			@Nullable ConversationAvatarProvider avatarProvider) {
		this(appId, extractor, replyHandler, replyProxy, imageProvider, imageCoordinator, avatarProvider, null);
	}

	public GenericNotificationEnhancer(@NonNull String appId, @NonNull ConversationExtractor extractor,
			@Nullable DirectReplyHandler replyHandler, @Nullable RemoteInputReplyProxy replyProxy,
			@Nullable ImagePreviewProvider imageProvider, @Nullable ImageLoadCoordinator imageCoordinator,
			@Nullable ConversationAvatarProvider avatarProvider,
			@Nullable VoiceTranscriptionProvider voiceProvider) {
		this.appId = appId;
		this.extractor = extractor;
		this.replyHandler = replyHandler;
		this.replyProxy = replyProxy;
		this.imageProvider = imageProvider;
		this.imageCoordinator = imageCoordinator;
		this.avatarProvider = avatarProvider;
		this.voiceProvider = voiceProvider;
	}

	@Override @NonNull
	public EnhancementResult enhance(@NonNull EnhancementRequest request) {
		try {
			Notification original = request.notification;
			if (original == null || original.extras == null) return EnhancementResult.passthrough();
			// Our own updates (image ready, avatar, reply echo) must never be decorated again.
			if (original.extras.getBoolean(OWNED_EXTRA, false)) return EnhancementResult.passthrough();
			ConversationSnapshot snapshot = extractor.extract(request);
			if (snapshot == null || snapshot.messages().isEmpty()) return EnhancementResult.passthrough();
			NormalizedMessage latest = snapshot.latestMessage();
			if (latest == null) return EnhancementResult.passthrough();

			long generation = generations.incrementAndGet();
			Notification.Action replyAction = createReplyAction(request, snapshot, latest, original, generation);
			Notification built = build(request.context, original, snapshot, generation, replyAction, null, null);
			if (built == null) return EnhancementResult.passthrough();

			scheduleImagePreview(request, snapshot, generation, replyAction);
			scheduleAvatar(request, snapshot, generation, replyAction);
			scheduleVoice(request, snapshot, generation, replyAction);
			return EnhancementResult.replace(built);
		} catch (Throwable failure) {
			// Any failure keeps the host notification exactly as posted.
			return EnhancementResult.passthrough();
		}
	}

	@Nullable
	private Notification.Action createReplyAction(EnhancementRequest request, ConversationSnapshot snapshot,
			NormalizedMessage latest, Notification original, long generation) {
		if (!snapshot.isReplyAvailable() || replyHandler == null || replyProxy == null) return null;
		if (!replyHandler.isAvailable(latest)) return null;
		DirectReplyHandler.Registration registration = replyHandler.prepare(snapshot, latest, original);
		if (registration == null) return null;
		Notification.Action action = replyProxy.createAction(request.id, request.tag,
				snapshot.conversationId(), latest.messageId(), generation, registration);
		return action;
	}

	@Nullable
	private Notification build(Context context, Notification original, ConversationSnapshot snapshot,
			long generation, @Nullable Notification.Action replyAction,
			@Nullable android.graphics.Bitmap picture, @Nullable android.graphics.Bitmap explicitAvatar) {
		android.graphics.drawable.Icon smallIcon = original.getSmallIcon();
		if (smallIcon == null) return null;
		String channelId = original.getChannelId();
		if (channelId == null) return null;
		int flags = original.flags;
		NotificationCompat.Builder builder = new NotificationCompat.Builder(context, channelId)
				.setSmallIcon(IconCompat.createFromIcon(context, smallIcon))
				.setContentTitle(snapshot.title())
				.setWhen(original.when > 0 ? original.when : System.currentTimeMillis())
				.setShowWhen(true)
				.setAutoCancel(true)
				.setOnlyAlertOnce((flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0)
				.setOngoing((flags & Notification.FLAG_ONGOING_EVENT) != 0)
				.setContentIntent(original.contentIntent)
				.setDeleteIntent(original.deleteIntent)
				.setColor(original.color)
				.setGroup(original.getGroup())
				.setCategory(original.category)
				.setVisibility(original.visibility)
				.setPriority(original.priority);

		// OriginOS/vivo (and stock Android conversation features) rely on the host's original
		// launch intents and conversation shortcut: keep them byte-for-byte so the notification
		// stays a real host conversation that supports the mini-window drag-down gesture.
		try {
			if (original.fullScreenIntent != null) {
				builder.setFullScreenIntent(original.fullScreenIntent,
						(flags & Notification.FLAG_HIGH_PRIORITY) != 0);
			}
			final String shortcutId = original.getShortcutId();
			if (shortcutId != null && !shortcutId.isEmpty()) {
				builder.setShortcutId(shortcutId);
			}
			if (original.getTimeoutAfter() > 0) {
				builder.setTimeoutAfter(original.getTimeoutAfter());
			}
		} catch (Throwable ignored) {
			// Optional conversation metadata; the notification stays valid without it.
		}

		// Prefer an adapter-resolved real contact/group avatar; otherwise preserve the host
		// notification's large icon instead of letting MessagingStyle fall back to the app icon.
		IconCompat avatarIcon = null;
		try {
			android.graphics.Bitmap providerAvatar = explicitAvatar;
			if ((providerAvatar == null || providerAvatar.isRecycled()) && avatarProvider != null) {
				providerAvatar = avatarProvider.loadAvatar(context, snapshot);
			}
			if (providerAvatar != null && !providerAvatar.isRecycled()) {
				builder.setLargeIcon(providerAvatar);
				avatarIcon = IconCompat.createWithBitmap(providerAvatar);
			} else {
				final Icon largeIcon = original.getLargeIcon();
				if (largeIcon != null) {
					builder.setLargeIcon(largeIcon);
					avatarIcon = IconCompat.createFromIcon(context, largeIcon);
				}
			}
		} catch (Throwable ignored) {
			avatarIcon = null;
		}

		NormalizedMessage latest = snapshot.latestMessage();
		final String transcript = voiceTranscriptFor(original, snapshot);
		String latestText = latest == null ? "" : latest.text();
		if (transcript != null && !latestText.contains(transcript)) {
			latestText = latestText.isEmpty() ? transcript : latestText + "\n" + transcript;
		}
		if (picture != null && latest != null) {
			// Generic fallback preview: a single image message replaces the text style.
			builder.setContentText(latest.text())
					.setStyle(new NotificationCompat.BigPictureStyle()
							.bigPicture(picture)
							.bigLargeIcon((android.graphics.Bitmap) null));
		} else {
			IconCompat selfIcon = null;
			try {
				android.graphics.Bitmap selfAvatar = avatarProvider == null
						? null : avatarProvider.loadSelfAvatar(context);
				if (selfAvatar != null && !selfAvatar.isRecycled()) {
					selfIcon = IconCompat.createWithBitmap(selfAvatar);
				}
			} catch (Throwable ignored) {
				selfIcon = null;
			}
			Person.Builder selfBuilder = new Person.Builder()
					.setName(snapshot.self().displayName)
					.setKey(snapshot.self().id);
			if (selfIcon != null) selfBuilder.setIcon(selfIcon);
			Person self = selfBuilder.build();
			NotificationCompat.MessagingStyle style = new NotificationCompat.MessagingStyle(self);
			final java.util.List<NormalizedMessage> allMessages = snapshot.messages();
			for (int index = 0; index < allMessages.size(); index++) {
				NormalizedMessage message = allMessages.get(index);
				Person person = null;
				if (!message.sender().self) {
					final Person.Builder personBuilder = new Person.Builder()
							.setName(message.sender().displayName)
							.setKey(message.sender().id);
					if (!snapshot.isGroup() && avatarIcon != null) personBuilder.setIcon(avatarIcon);
					person = personBuilder.build();
				}
				String text = message.text().isEmpty() ? " " : message.text();
				if (transcript != null && index == allMessages.size() - 1 && !text.contains(transcript)) {
					text = message.text().isEmpty() ? transcript : message.text() + "\n" + transcript;
				}
				style.addMessage(new NotificationCompat.MessagingStyle.Message(text, message.timestamp(), person));
			}
			style.setGroupConversation(snapshot.isGroup());
			if (snapshot.isGroup() || snapshot.messages().stream().allMatch(m -> m.sender().self))
				style.setConversationTitle(snapshot.title());
			else if (original.extras != null) {
				// Keep the host's own conversation title for 1:1 chats when it provided one.
				final CharSequence originalTitle = original.extras.getCharSequence(
						Notification.EXTRA_CONVERSATION_TITLE);
				if (originalTitle != null && originalTitle.length() > 0) {
					style.setConversationTitle(originalTitle);
				}
			}
			builder.setStyle(style);
			builder.setContentText(latestText.isEmpty() ? " " : latestText);
		}

		Bundle owned = new Bundle();
		owned.putBoolean(OWNED_EXTRA, true);
		owned.putString(ADAPTER_EXTRA, appId);
		owned.putLong(GENERATION_EXTRA, generation);
		owned.putString(CONVERSATION_EXTRA, snapshot.conversationId());
		if (transcript != null && latest != null) {
			owned.putString(VOICE_TRANSCRIPT_ID_EXTRA, latest.messageId());
			owned.putString(VOICE_TRANSCRIPT_TEXT_EXTRA, transcript);
		}
		builder.addExtras(owned);
		Notification notification = builder.build();

		// Keep the host's non-reply actions in order and append at most one reply action.
		List<Notification.Action> actions = new ArrayList<>();
		if (original.actions != null) {
			for (Notification.Action action : original.actions) {
				if (action == null || NotificationActions.findFreeFormRemoteInput(action) != null) continue;
				actions.add(action);
			}
		}
		if (replyAction != null) actions.add(replyAction);
		notification.actions = actions.isEmpty() ? null : actions.toArray(new Notification.Action[0]);
		return notification;
	}

	private void scheduleVoice(EnhancementRequest request, ConversationSnapshot snapshot,
			long generation, @Nullable Notification.Action replyAction) {
		if (voiceProvider == null || !voiceProvider.isEnabled()) return;
		NormalizedMessage latest = snapshot.latestMessage();
		if (latest == null || latest.kind() != NormalizedMessage.Kind.VOICE) return;
		final Context appContext = request.context;
		final int id = request.id;
		final String tag = request.tag;
		try {
			voiceProvider.request(snapshot, transcript -> {
				if (transcript == null || transcript.isEmpty()) return;
				mainHandler.post(() -> publishVoice(appContext, id, tag, generation, snapshot,
						replyAction, transcript, 0));
			});
		} catch (Throwable ignored) {
			// Voice transcription is best-effort; the rebuilt notification stays valid.
		}
	}

	private void publishVoice(Context context, int id, @Nullable String tag, long generation,
			ConversationSnapshot snapshot, @Nullable Notification.Action replyAction,
			@NonNull String transcript, int attempt) {
		try {
			NotificationManager manager = context.getSystemService(NotificationManager.class);
			if (manager == null) return;
			Notification active = null;
			for (android.service.notification.StatusBarNotification sbn : manager.getActiveNotifications()) {
				if (sbn.getId() == id && java.util.Objects.equals(tag, sbn.getTag())) {
					active = sbn.getNotification();
					break;
				}
			}
			if (active == null) {
				if (attempt < 3) {
					mainHandler.postDelayed(() -> publishVoice(context, id, tag, generation, snapshot,
							replyAction, transcript, attempt + 1), 150L);
				}
				return;
			}
			if (active.extras == null || !active.extras.getBoolean(OWNED_EXTRA, false)
					|| active.extras.getLong(GENERATION_EXTRA, 0) != generation) return;
			NormalizedMessage latest = snapshot.latestMessage();
			if (latest == null || latest.kind() != NormalizedMessage.Kind.VOICE) return;
			String bounded = boundedTranscript(transcript);
			if (bounded.isEmpty()) return;
			String original = latest.text();
			if (original.contains(bounded)) return;
			String combined = original.isEmpty() ? bounded : original + "\n" + bounded;
			List<NormalizedMessage> messages = new ArrayList<>(snapshot.messages());
			messages.set(messages.size() - 1, new NormalizedMessage(latest.conversationId(),
					latest.messageId(), latest.sender(), combined, latest.timestamp(),
					NormalizedMessage.Kind.VOICE, latest.image(), latest.firstAppearance(),
					latest.placeholderForImage()));
			ConversationSnapshot updatedSnapshot = new ConversationSnapshot(snapshot.appId(),
					snapshot.conversationId(), snapshot.title(), snapshot.isGroup(), snapshot.self(),
					messages, snapshot.replyCallback(), snapshot.replyLabel(), snapshot.isReplyAvailable());
			Notification updated = build(context, active, updatedSnapshot, generation, replyAction,
					null, null);
			if (updated == null) return;
			if (updated.extras == null) updated.extras = new Bundle();
			updated.extras.putString(VOICE_TRANSCRIPT_ID_EXTRA, latest.messageId());
			updated.extras.putString(VOICE_TRANSCRIPT_TEXT_EXTRA, bounded);
			updated.flags |= Notification.FLAG_ONLY_ALERT_ONCE;
			manager.notify(tag, id, updated);
		} catch (Throwable ignored) {
			// Any failure keeps the already posted notification unchanged.
		}
	}

	@Nullable private static String voiceTranscriptFor(Notification original,
			ConversationSnapshot snapshot) {
		if (original.extras == null) return null;
		final String id = original.extras.getString(VOICE_TRANSCRIPT_ID_EXTRA);
		final String text = original.extras.getString(VOICE_TRANSCRIPT_TEXT_EXTRA);
		final NormalizedMessage latest = snapshot.latestMessage();
		if (id == null || text == null || text.isEmpty() || latest == null
				|| latest.kind() != NormalizedMessage.Kind.VOICE) return null;
		return latest.messageId().equals(id) ? text : null;
	}

	@NonNull private static String boundedTranscript(@Nullable String transcript) {
		if (transcript == null) return "";
		String trimmed = transcript.trim();
		if (trimmed.isEmpty()) return "";
		int end = Math.min(MAX_TRANSCRIPT_LENGTH, trimmed.length());
		if (end < trimmed.length() && end > 0 && Character.isHighSurrogate(trimmed.charAt(end - 1))) end--;
		return trimmed.substring(0, end);
	}

	private void scheduleImagePreview(EnhancementRequest request, ConversationSnapshot snapshot,
			long generation, @Nullable Notification.Action replyAction) {
		if (imageProvider == null || imageCoordinator == null || !imageProvider.isEnabled()) return;
		NormalizedMessage imageMessage = snapshot.latestImageMessage();
		if (imageMessage == null || imageMessage.image() == null) return;
		int waitMillis = ModuleSettings.readImageWaitMillis(request.preferences);
		long deadline = SystemClock.elapsedRealtime() + waitMillis;
		ImageRequest imageRequest = new ImageRequest(request.context, imageMessage, imageMessage.image(), deadline);
		final Context appContext = request.context;
		final int id = request.id;
		final String tag = request.tag;
		imageCoordinator.request(imageRequest, TARGET_IMAGE_WIDTH, TARGET_IMAGE_HEIGHT, waitMillis,
				(token, result) -> {
					if (result == null) return; // timeout without candidate: keep the original notification
					mainHandler.post(() -> publishImage(appContext, id, tag, generation, snapshot,
							replyAction, result.bitmap));
				});
	}

	private void publishImage(Context context, int id, String tag, long generation, ConversationSnapshot snapshot,
			@Nullable Notification.Action replyAction, android.graphics.Bitmap bitmap) {
		try {
			NotificationManager manager = context.getSystemService(NotificationManager.class);
			if (manager == null) { bitmap.recycle(); return; }
			Notification active = null;
			for (android.service.notification.StatusBarNotification sbn : manager.getActiveNotifications()) {
				if (sbn.getId() == id && java.util.Objects.equals(tag, sbn.getTag())) {
					active = sbn.getNotification();
					break;
				}
			}
			if (active == null || active.extras == null
					|| !active.extras.getBoolean(OWNED_EXTRA, false)
					|| active.extras.getLong(GENERATION_EXTRA, 0) != generation) {
				bitmap.recycle();
				return; // notification changed or was removed while the image was loading
			}
			Notification updated = build(context, active, snapshot, generation, replyAction, bitmap, null);
			if (updated == null) { bitmap.recycle(); return; }
			manager.notify(tag, id, updated);
		} catch (Throwable failure) {
			if (!bitmap.isRecycled()) bitmap.recycle();
		}
	}

	private void scheduleAvatar(EnhancementRequest request, ConversationSnapshot snapshot,
			long generation, @Nullable Notification.Action replyAction) {
		if (avatarProvider == null) return;
		try {
			final Context appContext = request.context;
			final int id = request.id;
			final String tag = request.tag;
			avatarProvider.requestAvatar(appContext, snapshot, bitmap -> {
				if (bitmap == null || bitmap.isRecycled()) return;
				mainHandler.post(() -> publishAvatar(appContext, id, tag, generation, snapshot,
						replyAction, bitmap));
			});
		} catch (Throwable ignored) {
			// Avatar refresh is best-effort; the posted notification stays valid.
		}
	}

	private void publishAvatar(Context context, int id, @Nullable String tag, long generation,
			ConversationSnapshot snapshot, @Nullable Notification.Action replyAction,
			android.graphics.Bitmap bitmap) {
		try {
			NotificationManager manager = context.getSystemService(NotificationManager.class);
			if (manager == null) { bitmap.recycle(); return; }
			Notification active = null;
			for (android.service.notification.StatusBarNotification sbn : manager.getActiveNotifications()) {
				if (sbn.getId() == id && java.util.Objects.equals(tag, sbn.getTag())) {
					active = sbn.getNotification();
					break;
				}
			}
			if (active == null || active.extras == null
					|| !active.extras.getBoolean(OWNED_EXTRA, false)
					|| active.extras.getLong(GENERATION_EXTRA, 0) != generation) {
				bitmap.recycle();
				return; // notification changed or was removed while the avatar was loading
			}
			Notification updated = build(context, active, snapshot, generation, replyAction, null, bitmap);
			if (updated == null) { bitmap.recycle(); return; }
			updated.flags |= Notification.FLAG_ONLY_ALERT_ONCE;
			manager.notify(tag, id, updated);
		} catch (Throwable failure) {
			if (!bitmap.isRecycled()) bitmap.recycle();
		}
	}

}
