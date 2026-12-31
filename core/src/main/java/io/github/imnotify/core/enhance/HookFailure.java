package io.github.imnotify.core.enhance;

/**
 * Immutable record of one isolated module hook failure. Only plugin/hook ids, the exception type
 * and a sanitized stack frame are kept: user message content, file paths and transcripts never
 * enter the record.
 */
public final class HookFailure {
	public final long timestampMillis;
	public final String pluginId;
	public final String hook;
	public final String errorType;
	public final String frame;
	public final int count;

	public HookFailure(long timestampMillis, String pluginId, String hook, String errorType,
			String frame, int count) {
		this.timestampMillis = timestampMillis;
		this.pluginId = pluginId;
		this.hook = hook;
		this.errorType = errorType;
		this.frame = frame;
		this.count = count;
	}

	@Override public String toString() {
		return "HookFailure{plugin=" + pluginId + ", hook=" + hook + ", type=" + errorType
				+ ", count=" + count + "}";
	}
}
