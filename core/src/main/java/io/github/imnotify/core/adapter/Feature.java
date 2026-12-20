package io.github.imnotify.core.adapter;

/** Capabilities an adapter may expose. Each feature is probed and gated independently. */
public enum Feature {
	NOTIFICATION_ENHANCEMENT,
	DIRECT_REPLY,
	QUICK_REPLY,
	IMAGE_PREVIEW,
	NORMAL_IMAGE_FETCH,
	MARKDOWN,
	EMOJI_PRESERVE,
	VOICE_TRANSCRIPTION,
	READ_EVENTS,
	RECALL,
	SWIPE_TO_READ
}
