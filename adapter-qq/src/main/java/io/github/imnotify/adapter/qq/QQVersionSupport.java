package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.EnumMap;
import java.util.List;

import io.github.imnotify.core.adapter.BuildId;
import io.github.imnotify.core.adapter.Capability;
import io.github.imnotify.core.adapter.Feature;
import io.github.imnotify.core.adapter.SupportReport;
import io.github.imnotify.core.adapter.VersionRange;
import io.github.imnotify.core.adapter.VersionSupport;

/**
 * QQ version declaration. Exact registry entries unlock host-internal notification/media/voice
 * behavior after the adapter's runtime profile validation; unknown builds stay on the standard
 * Notification API path (GENERIC_ONLY / UNSUPPORTED) and never crash.
 */
public final class QQVersionSupport implements VersionSupport {
	public static final String ADAPTER_ID = "qq";

	@Override @NonNull public String adapterLabel() {
		return "QQ";
	}

	@Override @NonNull public List<VersionRange> declaredRanges() {
		return QQVersionRegistry.allRanges();
	}

	@Override @NonNull
	public Capability capability(@NonNull Feature feature, @Nullable BuildId build) {
		if (build == null) return Capability.UNSUPPORTED;
		// Only registry entries may unlock host-internal behavior.
		if (QQVersionRegistry.matches(build.versionName, build.versionCode, feature)) return Capability.EXACT;
		switch (feature) {
			case NOTIFICATION_ENHANCEMENT:
			case QUICK_REPLY:
			case IMAGE_PREVIEW:
			case DIRECT_REPLY:
				return Capability.GENERIC_ONLY;
			default:
				// NORMAL_IMAGE_FETCH, MARKDOWN, EMOJI_PRESERVE, VOICE_TRANSCRIPTION,
				// READ_EVENTS, RECALL, SWIPE_TO_READ are not implemented for QQ in phase 1.
				return Capability.UNSUPPORTED;
		}
	}

	@Override @NonNull
	public SupportReport report(@Nullable BuildId build) {
		try {
			EnumMap<Feature, Capability> capabilities = new EnumMap<>(Feature.class);
			for (Feature feature : Feature.values()) capabilities.put(feature, capability(feature, build));
			boolean exact = build != null && !QQVersionRegistry.isEmpty() && capabilities.values().contains(Capability.EXACT);
			return new SupportReport(ADAPTER_ID, build, false, exact, null, capabilities);
		} catch (Throwable failure) {
			return SupportReport.genericOnly(ADAPTER_ID, build, failure.getClass().getSimpleName());
		}
	}
}
