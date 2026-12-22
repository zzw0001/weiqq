package io.github.imnotify.core.notify;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.model.ConversationSnapshot;

/**
 * Adapter-owned notification-side voice transcription. The shared enhancer calls
 * {@link #request} only when the latest normalized message is marked VOICE and the provider
 * reports enabled. Providers may answer synchronously or asynchronously; the enhancer validates
 * the notification generation before publishing the updated text. Failures leave the original
 * notification text untouched. Neither providers nor the enhancer log transcript content.
 */
public interface VoiceTranscriptionProvider {
	/** True when notification-side voice transcription is enabled. */
	boolean isEnabled();

	interface Callback {
		/** Empty or null transcript means no update; the original notification stays unchanged. */
		void onTranscript(@Nullable String transcript);
	}

	/** Requests the transcript for the latest voice message; no-op when not applicable. */
	void request(@NonNull ConversationSnapshot snapshot, @NonNull Callback callback);
}
