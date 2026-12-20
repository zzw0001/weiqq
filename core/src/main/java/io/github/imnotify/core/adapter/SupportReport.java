package io.github.imnotify.core.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Serializable-by-hand probe result shown in the companion UI and used for routing fallbacks. */
public final class SupportReport {
	public final String adapterId;
	@Nullable public final BuildId build;
	@Nullable public final String failure;
	public final boolean installed;
	public final boolean supportedBuild;
	private final Map<Feature, Capability> capabilities;

	public SupportReport(@NonNull String adapterId, @Nullable BuildId build, boolean installed,
			boolean supportedBuild, @Nullable String failure, @NonNull Map<Feature, Capability> capabilities) {
		this.adapterId = adapterId;
		this.build = build;
		this.installed = installed;
		this.supportedBuild = supportedBuild;
		this.failure = failure;
		EnumMap<Feature, Capability> copy = new EnumMap<>(Feature.class);
		copy.putAll(capabilities);
		this.capabilities = Collections.unmodifiableMap(copy);
	}

	public Capability capability(Feature feature) {
		Capability value = capabilities.get(feature);
		return value == null ? Capability.UNSUPPORTED : value;
	}

	public Map<Feature, Capability> capabilities() {
		return capabilities;
	}

	/** A build that only gets standard Notification API handling. */
	public static SupportReport genericOnly(String adapterId, @Nullable BuildId build, @Nullable String failure) {
		EnumMap<Feature, Capability> map = new EnumMap<>(Feature.class);
		for (Feature feature : Feature.values()) map.put(feature, Capability.GENERIC_ONLY);
		map.put(Feature.NORMAL_IMAGE_FETCH, Capability.UNSUPPORTED);
		map.put(Feature.VOICE_TRANSCRIPTION, Capability.UNSUPPORTED);
		map.put(Feature.READ_EVENTS, Capability.UNSUPPORTED);
		map.put(Feature.RECALL, Capability.UNSUPPORTED);
		map.put(Feature.SWIPE_TO_READ, Capability.UNSUPPORTED);
		map.put(Feature.MARKDOWN, Capability.GENERIC_ONLY);
		map.put(Feature.EMOJI_PRESERVE, Capability.GENERIC_ONLY);
		return new SupportReport(adapterId, build, false, false, failure, map);
	}

	public static SupportReport unsupported(String adapterId, @Nullable BuildId build, @Nullable String failure) {
		SupportReport generic = genericOnly(adapterId, build, failure);
		EnumMap<Feature, Capability> map = new EnumMap<>(Feature.class);
		for (Feature feature : Feature.values()) map.put(feature, Capability.UNSUPPORTED);
		return new SupportReport(adapterId, build, false, false, failure, map);
	}
}
