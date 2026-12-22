package io.github.imnotify.adapter.qq;

import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.notify.VoiceTranscriptionProvider;

/**
 * QQ 9.2.70 notification-side voice transcription. It only reads QQ's version-profiled kernel
 * message data, reuses an already successful transcription when present, and otherwise asks QQ's
 * own kernel translatePtt2Text entry to transcribe the received voice message. The refreshed
 * PttElement text is read back through the kernel API; no host object or database is written
 * directly. Logs contain metadata only, never transcript text.
 */
final class QQVoiceTranscriptionProvider implements VoiceTranscriptionProvider {
	private static final String TAG = "ImNotify.QQ.Voice";
	private static final long SUCCESS_TTL_MS = 10L * 60_000L;
	private static final long FAILED_TTL_MS = 30_000L;
	private static final int MAX_ENTRIES = 32;
	private static final long LOOKUP_TIMEOUT_MS = 220L;
	private static final long CALLBACK_TIMEOUT_MS = 18_000L;
	private static final int POLL_ATTEMPTS = 24;
	private static final long POLL_INTERVAL_MS = 150L;

	private static final class VoiceTask {
		final String key;
		int state; // 0 = in flight, 1 = success, 2 = failed
		long updatedAt;
		@Nullable String transcript;
		final List<Callback> callbacks = new ArrayList<>(2);

		VoiceTask(String key, long now) {
			this.key = key;
			this.updatedAt = now;
		}
	}

	private final AdapterContext adapterContext;
	private final QQKernelBridge bridge;
	private final LinkedHashMap<String, VoiceTask> entries = new LinkedHashMap<>(16, 0.75f, false) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, VoiceTask> eldest) {
			return size() > MAX_ENTRIES;
		}
	};
	private ExecutorService executor;
	private volatile boolean shutdown;

	QQVoiceTranscriptionProvider(@NonNull AdapterContext adapterContext, @NonNull QQKernelBridge bridge) {
		this.adapterContext = adapterContext;
		this.bridge = bridge;
	}

	@Override public boolean isEnabled() {
		return !shutdown
				&& ModuleSettings.readBoolean(adapterContext.preferences, ModuleSettings.KEY_QQ_ENABLED)
				&& ModuleSettings.readBoolean(adapterContext.preferences,
						ModuleSettings.KEY_QQ_VOICE_TRANSCRIBE)
				&& bridge.isVoiceTranscriptionAvailable();
	}

	@Override public void request(@NonNull ConversationSnapshot snapshot, @NonNull Callback callback) {
		if (!isEnabled()) return;
		final NormalizedMessage latest = snapshot.latestMessage();
		if (latest == null || latest.kind() != NormalizedMessage.Kind.VOICE) return;
		final Long parsedMsgId = QQConversationExtractor.parseQqMessageId(latest.messageId());
		final String[] conversation = parseConversation(snapshot.conversationId());
		if (conversation == null) return;
		final long msgId = parsedMsgId == null ? 0L : parsedMsgId;
		final String key = snapshot.conversationId() + "#"
				+ (msgId > 0 ? Long.toString(msgId) : "latest");
		final long now = SystemClock.elapsedRealtime();
		VoiceTask start = null;
		VoiceTask completed = null;
		try {
			synchronized (entries) {
				prune(now);
				VoiceTask entry = entries.get(key);
				if (entry != null) {
					if (entry.state == 0) {
						entry.callbacks.add(callback);
						return;
					}
					long age = now - entry.updatedAt;
					if (entry.state == 1 && age <= SUCCESS_TTL_MS) {
						completed = entry;
					} else if (entry.state == 2 && age <= FAILED_TTL_MS) {
						return;
					} else {
						entries.remove(key);
					}
				}
				if (completed == null) {
					entry = new VoiceTask(key, now);
					entry.callbacks.add(callback);
					entries.put(key, entry);
					start = entry;
				}
			}
		} catch (Throwable failure) {
			Log.w(TAG, "voice_queue_failed type=" + failure.getClass().getSimpleName());
			return;
		}
		if (completed != null) {
			safeCallback(callback, completed.transcript);
			return;
		}
		final VoiceTask task = start;
		if (task == null) return;
		final int chatType;
		try {
			chatType = Integer.parseInt(conversation[0]);
		} catch (NumberFormatException invalid) {
			finish(task, null);
			return;
		}
		try {
			executor().execute(() -> run(task, snapshot, msgId, chatType, conversation[1]));
		} catch (Throwable failure) {
			Log.w(TAG, "voice_schedule_failed type=" + failure.getClass().getSimpleName());
			finish(task, null);
		}
	}

	private void run(VoiceTask task, ConversationSnapshot snapshot, long msgId, int chatType,
			String peerUid) {
		try {
			if (!isEnabled()) { finish(task, null); return; }
			final QQNotificationTargetStore.Target target =
					QQNotificationTargetStore.find(snapshot.conversationId());
			final String guildId = target != null && peerUid.equals(target.peerUid)
					? target.guildId : "";
			final QQKernelBridge.ContactInfo contact =
					bridge.createContact(chatType, peerUid, guildId);
			if (contact == null) { finish(task, null); return; }
			QQKernelBridge.MessageInfo message = lookup(contact, msgId);
			if (message == null) {
				Log.i(TAG, "voice_message_missing");
				finish(task, null);
				return;
			}
			final QQKernelBridge.ElementInfo element = message.firstPttElement();
			if (element == null || element.pttElement == null) { finish(task, null); return; }
			final long targetMsgId = message.msgId;
			final String cached = bridge.pttText(message);
			if (!isEmpty(cached)) { finish(task, cached); return; }
			final CountDownLatch latch = new CountDownLatch(1);
			final AtomicBoolean success = new AtomicBoolean(false);
			final boolean requested = bridge.requestPttTranscription(contact, message, element, ok -> {
				success.set(ok);
				latch.countDown();
			});
			if (!requested) { finish(task, null); return; }
			if (!latch.await(CALLBACK_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
				Log.i(TAG, "voice_translate_timeout");
				finish(task, null);
				return;
			}
			if (!success.get()) {
				Log.i(TAG, "voice_translate_rejected");
				finish(task, null);
				return;
			}
			String transcript = null;
			for (int attempt = 0; attempt < POLL_ATTEMPTS && !shutdown; attempt++) {
				transcript = refreshTranscript(contact, targetMsgId);
				if (!isEmpty(transcript)) break;
				try {
					Thread.sleep(POLL_INTERVAL_MS);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					break;
				}
			}
			if (!isEmpty(transcript)) {
				Log.i(TAG, "voice_transcribed ok=true");
				finish(task, transcript);
			} else {
				Log.i(TAG, "voice_transcribed ok=false");
				finish(task, null);
			}
		} catch (Throwable failure) {
			Log.w(TAG, "voice_request_failed type=" + failure.getClass().getSimpleName());
			finish(task, null);
		}
	}

	@Nullable private QQKernelBridge.MessageInfo lookup(QQKernelBridge.ContactInfo contact, long msgId) {
		if (msgId > 0) {
			QQKernelBridge.MessageInfo message = bridge.findMessage(contact, msgId, LOOKUP_TIMEOUT_MS);
			if (message != null && message.firstPttElement() != null) return message;
		}
		final List<QQKernelBridge.MessageInfo> latest =
				bridge.findLatestMessages(contact, 6, LOOKUP_TIMEOUT_MS + 80L);
		QQKernelBridge.MessageInfo newestPtt = null;
		for (QQKernelBridge.MessageInfo item : latest) {
			if (item.firstPttElement() == null) continue;
			if (msgId > 0 && item.msgId != msgId) continue;
			if (newestPtt == null || item.msgTime > newestPtt.msgTime
					|| (item.msgTime == newestPtt.msgTime && item.msgSeq > newestPtt.msgSeq)) {
				newestPtt = item;
			}
		}
		return newestPtt;
	}

	@Nullable private String refreshTranscript(QQKernelBridge.ContactInfo contact, long msgId) {
		if (msgId <= 0) return null;
		QQKernelBridge.MessageInfo message = bridge.findMessage(contact, msgId, LOOKUP_TIMEOUT_MS);
		if (message == null) {
			final List<QQKernelBridge.MessageInfo> latest =
					bridge.findLatestMessages(contact, 6, LOOKUP_TIMEOUT_MS + 80L);
			for (QQKernelBridge.MessageInfo item : latest) {
				if (item.msgId == msgId) { message = item; break; }
			}
		}
		if (message == null || message.firstPttElement() == null) return null;
		return bridge.pttText(message);
	}

	private void finish(VoiceTask task, @Nullable String transcript) {
		if (shutdown) return;
		final List<Callback> callbacks;
		synchronized (entries) {
			if (task.state != 0) return;
			task.updatedAt = SystemClock.elapsedRealtime();
			if (!isEmpty(transcript)) {
				task.transcript = transcript;
				task.state = 1;
			} else {
				task.state = 2;
			}
			callbacks = new ArrayList<>(task.callbacks);
			task.callbacks.clear();
		}
		for (Callback callback : callbacks) safeCallback(callback, transcript);
	}

	private static void safeCallback(Callback callback, @Nullable String transcript) {
		try {
			callback.onTranscript(transcript);
		} catch (Throwable ignored) {
			// Publishing is best-effort and must never break the transcription queue.
		}
	}

	private void prune(long now) {
		entries.entrySet().removeIf(item -> {
			VoiceTask entry = item.getValue();
			if (entry.state == 0) return false;
			long ttl = entry.state == 1 ? SUCCESS_TTL_MS : FAILED_TTL_MS;
			return now - entry.updatedAt > ttl || now < entry.updatedAt;
		});
	}

	private synchronized ExecutorService executor() {
		if (executor == null) {
			executor = Executors.newSingleThreadExecutor(runnable -> {
				Thread thread = new Thread(runnable, "WQ-QQ-Voice");
				thread.setDaemon(true);
				return thread;
			});
		}
		return executor;
	}

	void shutdown() {
		shutdown = true;
		synchronized (entries) {
			for (VoiceTask entry : entries.values()) entry.callbacks.clear();
			entries.clear();
		}
		synchronized (this) {
			if (executor != null) {
				executor.shutdownNow();
				executor = null;
			}
		}
	}

	@Nullable private static String[] parseConversation(@Nullable String conversationId) {
		if (conversationId == null || !conversationId.startsWith("qq|")) return null;
		final String[] parts = conversationId.split("\\|", 3);
		if (parts.length != 3 || parts[1].isEmpty() || parts[2].isEmpty()) return null;
		if (!"1".equals(parts[1])) return null; // QQ group notifications stay native.
		return new String[]{parts[1], parts[2]};
	}

	private static boolean isEmpty(@Nullable String value) {
		return value == null || value.isEmpty();
	}
}
