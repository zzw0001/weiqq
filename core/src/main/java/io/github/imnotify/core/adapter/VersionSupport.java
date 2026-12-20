package io.github.imnotify.core.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * Version declaration owned by each adapter. It must never throw for unknown builds: unknown
 * builds degrade to GENERIC_ONLY / UNSUPPORTED and the pipeline keeps the original notification.
 */
public interface VersionSupport {
	@NonNull String adapterLabel();

	/** Verified version ranges, used for UI display and coarse capability decisions. */
	@NonNull List<VersionRange> declaredRanges();

	/**
	 * Capability for one feature on the installed build, after optional runtime signature
	 * validation inside the target process. Must be cheap and side-effect free for UI use.
	 */
	@NonNull Capability capability(@NonNull Feature feature, @Nullable BuildId build);

	@NonNull SupportReport report(@Nullable BuildId build);
}
