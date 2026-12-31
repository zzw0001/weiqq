package io.github.imnotify.core.reply;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.imnotify.core.model.ReplyCallback;

/**
 * Adapter-independent direct-reply bridge.
 *
 * <p>SystemUI fills the RemoteInput and sends the module's explicit mutable PendingIntent.
 * This receiver extracts the text, hands it to the adapter's {@link DirectReplyHandler.Registration}
 * and reports the dispatch result. The proxy PendingIntent is always explicit and carries
 * FLAG_MUTABLE on Android 12+; Android 14 rejects implicit mutable PendingIntents.
 */
public final class RemoteInputReplyProxy {
	private static final String TAG = "ImNotify.ReplyProxy";
	private static final long DEDUPE_TTL_MS = 5000L;
	// Dedicated reply-request-code band; never shares a requestCode with any contentIntent /
	// deleteIntent so RemoteInput delivery stays independent of the conversation launch intent.
	private static final int REPLY_REQUEST_CODE_BASE = 0x69570000;

	public interface Listener {
		/**
		 * Called on the main thread after a reply was dispatched.
		 * @param dispatched local dispatch success, not network delivery.
		 */
		void onReplyFinished(int notificationId, @Nullable String tag, long generation,
				@NonNull String conversationId, @NonNull String messageId,
				@NonNull CharSequence text, boolean dispatched);
	}

	private final Context context;
	private final String action;
	private final Handler mainHandler = new Handler(Looper.getMainLooper());
	private final Map<String, PendingReply> pending = new ConcurrentHashMap<>();
	private final Set<String> recentSubmissions = Collections.newSetFromMap(new ConcurrentHashMap<>());
	private final AtomicInteger sequence = new AtomicInteger();
	@Nullable private final Listener listener;
	private boolean registered;

	public RemoteInputReplyProxy(@NonNull Context context, @NonNull String adapterId, @Nullable Listener listener) {
		Context app = context.getApplicationContext();
		this.context = app != null ? app : context;
		this.action = "io.github.imnotify.action.REPLY." + adapterId;
		this.listener = listener;
	}

	/** Builds a reply action whose PendingIntent routes through this proxy receiver. */
	@NonNull
	public Notification.Action createAction(int notificationId, @NonNull String conversationId,
			@NonNull String messageId, @NonNull DirectReplyHandler.Registration registration) {
		return createAction(notificationId, null, conversationId, messageId, 0L, registration);
	}

	/** Builds a reply action with the notification tag and generation for stable post-reply updates. */
	@NonNull
	public Notification.Action createAction(int notificationId, @Nullable String tag,
			@NonNull String conversationId, @NonNull String messageId, long generation,
			@NonNull DirectReplyHandler.Registration registration) {
		ensureRegistered();
		int seq = sequence.incrementAndGet();
		String key = notificationId + "|" + messageId + "|" + seq;
		pending.put(key, new PendingReply(notificationId, tag, generation, conversationId,
				messageId, registration));
		while (pending.size() > 128) {
			String oldest = pending.keySet().iterator().next();
			if (oldest.equals(key)) break;
			pending.remove(oldest);
		}
		Intent proxy = new Intent(action)
				.setPackage(context.getPackageName())
				// Data makes every proxy PendingIntent distinct without relying on request codes.
				.setData(Uri.fromParts("imnotify", "reply", key))
				.putExtra("imnotify.replyKey", key);
		PendingIntent target = PendingIntent.getBroadcast(context, REPLY_REQUEST_CODE_BASE + seq,
				proxy, NotificationActions.mutablePendingIntentFlags());
		return NotificationActions.buildReplyAction(target, registration.resultKey(),
				registration.label(), registration.choices(), null);
	}

	private void ensureRegistered() {
		if (registered) return;
		IntentFilter filter = new IntentFilter(action);
		filter.addDataScheme("imnotify");
		// SystemUI sends the PendingIntent with the host app's identity, so the dynamic receiver
		// stays non-exported while still receiving the fill-in result.
		ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
		registered = true;
	}

	private final BroadcastReceiver receiver = new BroadcastReceiver() {
		@Override public void onReceive(Context ctx, Intent intent) {
			try {
				handleProxyIntent(intent);
			} catch (Throwable failure) {
				Log.w(TAG, "reply_proxy_failed type=" + failure.getClass().getSimpleName());
			}
		}
	};

	private void handleProxyIntent(@Nullable Intent intent) {
		if (intent == null) return;
		String key = intent.getStringExtra("imnotify.replyKey");
		PendingReply reply = key == null ? null : pending.get(key);
		if (reply == null) return;
		Bundle results = RemoteInput.getResultsFromIntent(intent);
		if (results == null) return;
		CharSequence input = results.getCharSequence(reply.registration.resultKey());
		if (input == null || input.length() == 0) return;
		String dedupeKey = key + ":" + input;
		if (!recentSubmissions.add(dedupeKey)) return;
		mainHandler.postDelayed(() -> recentSubmissions.remove(dedupeKey), DEDUPE_TTL_MS);
		// Keep the pending registration for this action generation: SystemUI may reuse the same
		// notification action after the first local reply echo, so a second reply from the same
		// notification must still dispatch instead of being silently dropped.
		try {
			reply.registration.dispatch(input, (dispatched, reason) -> {
				if (listener != null) {
					mainHandler.post(() -> {
						try {
							listener.onReplyFinished(reply.notificationId, reply.tag,
									reply.generation, reply.conversationId, reply.messageId,
									input, dispatched);
						} catch (RuntimeException ignored) {}
					});
				}
				if (!dispatched) Log.i(TAG, "reply_dispatch_failed reason=" + reason);
			});
		} catch (Throwable failure) {
			Log.w(TAG, "reply_dispatch_failed type=" + failure.getClass().getSimpleName());
		}
	}

	public void unregister() {
		pending.clear();
		recentSubmissions.clear();
		if (registered) {
			try { context.unregisterReceiver(receiver); } catch (RuntimeException ignored) {}
			registered = false;
		}
	}

	private static final class PendingReply {
		final int notificationId;
		@Nullable final String tag;
		final long generation;
		final String conversationId;
		final String messageId;
		final DirectReplyHandler.Registration registration;

		PendingReply(int notificationId, @Nullable String tag, long generation,
				String conversationId, String messageId,
				DirectReplyHandler.Registration registration) {
			this.notificationId = notificationId;
			this.tag = tag;
			this.generation = generation;
			this.conversationId = conversationId;
			this.messageId = messageId;
			this.registration = registration;
		}
	}
}
