package com.oasisfeng.nevo.decorators.wechat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.imnotify.core.adapter.BuildId;
import io.github.imnotify.core.adapter.Capability;
import io.github.imnotify.core.adapter.Feature;
import io.github.imnotify.core.adapter.SupportReport;
import io.github.imnotify.core.adapter.VersionRange;
import io.github.imnotify.core.adapter.VersionSupport;

/**
 * Version declarations collected from the existing, APK-verified WeChat profiles in this
 * package. Nothing here is guessed: every exact pair comes from WeChatReplyProfile,
 * WeChatImageProfile, WeChatRecallEvents, WeChatReadEvents or the feature tables below.
 * Unknown builds never install host-internal hooks and degrade to GENERIC_ONLY / UNSUPPORTED.
 */
public final class WeChatVersionSupport implements VersionSupport {
	public static final String ADAPTER_ID = "wechat";
	private static final String PACKAGE = WeChatDecorator.WECHAT_PACKAGE;

	/** Exact reply-profile versions (WeChatReplyProfile.candidates()). */
	private static final List<Build> REPLY_BUILDS = new ArrayList<>();
	/** Exact image-profile versions (WeChatImageProfile.CANDIDATES). */
	private static final List<Build> IMAGE_BUILDS = new ArrayList<>();
	/** Exact recall-profile versions (WeChatRecallEvents.CANDIDATES). */
	private static final List<Build> RECALL_BUILDS = new ArrayList<>();

	/** Exact voice versions declared by WeChatVoiceAdapter.profileFor(). */
	private static final List<Build> VOICE_BUILDS = Arrays.asList(
			new Build("8.0.79", 3183), new Build("8.0.79", 3200),
			new Build("8.0.80", 3200), new Build("8.0.80", 3202), new Build("8.0.80", 3220));
	/** Exact read/avatar versions declared by WeChatReadEvents / WeChatAvatar. */
	private static final List<Build> READ_AVATAR_BUILDS = Arrays.asList(
			new Build("8.0.79", 3182), new Build("8.0.79", 3183),
			new Build("8.0.80", 3200), new Build("8.0.80", 3202), new Build("8.0.80", 3220));
	/** Exact emoji versions declared by WeChatEmojiHooks.Profile. */
	private static final List<Build> EMOJI_BUILDS = Arrays.asList(
			new Build("8.0.79", 3182), new Build("8.0.79", 3183), new Build("8.0.79", 3200),
			new Build("8.0.80", 3200), new Build("8.0.80", 3202), new Build("8.0.80", 3220));
	/** Exact ClawBot versions declared by WeChatClawBotForward/Summary. */
	private static final List<Build> CLAWBOT_BUILDS = Arrays.asList(
			new Build("8.0.80", 3200), new Build("8.0.80", 3202), new Build("8.0.80", 3220));

	static {
		try {
			for (WeChatProfileSelector.Candidate<WeChatReplyProfile> candidate : WeChatReplyProfile.candidates())
				REPLY_BUILDS.add(new Build(candidate.versionName, candidate.verifiedCode));
		} catch (Throwable ignored) {}
		try {
			for (WeChatProfileSelector.Candidate<WeChatImageProfile> candidate : WeChatImageProfile.CANDIDATES)
				IMAGE_BUILDS.add(new Build(candidate.versionName, candidate.verifiedCode));
		} catch (Throwable ignored) {}
		try {
			for (WeChatProfileSelector.Candidate<WeChatRecallEvents.Profile> candidate : WeChatRecallEvents.Profile.CANDIDATES)
				RECALL_BUILDS.add(new Build(candidate.versionName, candidate.verifiedCode));
		} catch (Throwable ignored) {}
	}

	private final Map<Feature, List<VersionRange>> ranges = new EnumMap<>(Feature.class);
	private final List<VersionRange> allRanges;

	public WeChatVersionSupport() {
		// Reply profile gates only the synthetic reply helper; the generic native reply route is always available.
		ranges.put(Feature.DIRECT_REPLY, rangesOf("reply", REPLY_BUILDS, Feature.DIRECT_REPLY));
		ranges.put(Feature.IMAGE_PREVIEW, rangesOf("image_events", IMAGE_BUILDS, Feature.IMAGE_PREVIEW));
		ranges.put(Feature.NORMAL_IMAGE_FETCH, rangesOf("image_download", IMAGE_BUILDS, Feature.NORMAL_IMAGE_FETCH));
		ranges.put(Feature.RECALL, rangesOf("recall", RECALL_BUILDS, Feature.RECALL));
		ranges.put(Feature.VOICE_TRANSCRIPTION, rangesOf("voice", VOICE_BUILDS, Feature.VOICE_TRANSCRIPTION));
		ranges.put(Feature.READ_EVENTS, rangesOf("read", READ_AVATAR_BUILDS, Feature.READ_EVENTS));
		ranges.put(Feature.EMOJI_PRESERVE, rangesOf("emoji", EMOJI_BUILDS, Feature.EMOJI_PRESERVE));
		ranges.put(Feature.QUICK_REPLY, rangesOf("quick_reply", REPLY_BUILDS, Feature.QUICK_REPLY));
		ranges.put(Feature.MARKDOWN, rangesOf("markdown", REPLY_BUILDS, Feature.MARKDOWN));
		ranges.put(Feature.NOTIFICATION_ENHANCEMENT,
				rangesOf("notification", REPLY_BUILDS, Feature.NOTIFICATION_ENHANCEMENT));
		// Swipe-to-mark-read is a reserved extension; the migrated engine only supports click read.
		ranges.put(Feature.SWIPE_TO_READ, Collections.emptyList());
		allRanges = Collections.unmodifiableList(flatten());
	}

	private static List<VersionRange> rangesOf(String labelPrefix, List<Build> builds, Feature feature) {
		List<VersionRange> result = new ArrayList<>(builds.size());
		for (Build build : builds) {
			if (build.versionName == null) continue;
			result.add(new VersionRange(labelPrefix + "-" + build.versionName + "/" + build.versionCode,
					build.versionName, build.versionCode, build.versionCode, EnumSet.of(feature)));
		}
		return Collections.unmodifiableList(result);
	}

	private List<VersionRange> flatten() {
		List<VersionRange> result = new ArrayList<>();
		for (List<VersionRange> list : ranges.values()) result.addAll(list);
		return result;
	}

	@Override @NonNull public String adapterLabel() {
		return "微信";
	}

	@Override @NonNull public List<VersionRange> declaredRanges() {
		return allRanges;
	}

	@Override @NonNull
	public Capability capability(@NonNull Feature feature, @Nullable BuildId build) {
		if (build == null) return Capability.UNSUPPORTED;
		if (feature == Feature.SWIPE_TO_READ) return Capability.UNSUPPORTED;
		boolean exactKnown = isKnownExact(build);
		if (!exactKnown) {
			// Same version name with an unknown code may still be probed at runtime for features
			// that upstream allowed experimental same-name matching.
			boolean sameNameExperimental = sameVersionName(build) && allowsExperimental(feature);
			if (sameNameExperimental) return Capability.EXPERIMENTAL;
			// Standard Notification handling is still safe on any build.
			return genericCapability(feature);
		}
		List<VersionRange> featureRanges = ranges.get(feature);
		if (featureRanges != null) {
			for (VersionRange range : featureRanges) if (range.covers(feature) && range.matches(build)) return Capability.EXACT;
		}
		// Known build without a verified profile for this feature.
		return genericCapability(feature);
	}

	private static Capability genericCapability(Feature feature) {
		switch (feature) {
			case NOTIFICATION_ENHANCEMENT:
			case DIRECT_REPLY:
			case QUICK_REPLY:
			case MARKDOWN:
			case IMAGE_PREVIEW:
			case EMOJI_PRESERVE:
				return Capability.GENERIC_ONLY;
			default:
				return Capability.UNSUPPORTED;
		}
	}

	private static boolean allowsExperimental(Feature feature) {
		// Upstream rules: only reply, image, recall and emoji support same-name unique probing.
		// Image download has no same-name fallback (see WeChatImageProfile candidate groups).
		return feature == Feature.DIRECT_REPLY || feature == Feature.IMAGE_PREVIEW
				|| feature == Feature.RECALL || feature == Feature.EMOJI_PRESERVE
				|| feature == Feature.NOTIFICATION_ENHANCEMENT;
	}

	private static boolean sameVersionName(BuildId build) {
		if (build.versionName == null) return false;
		for (List<VersionRange> list : ALL_FEATURE_RANGES) {
			for (VersionRange range : list)
				if (build.versionName.equals(range.versionName)) return true;
		}
		return false;
	}

	private static final List<List<VersionRange>> ALL_FEATURE_RANGES = Arrays.asList(
			rangesOf("reply", REPLY_BUILDS, Feature.DIRECT_REPLY),
			rangesOf("image", IMAGE_BUILDS, Feature.IMAGE_PREVIEW),
			rangesOf("recall", RECALL_BUILDS, Feature.RECALL),
			rangesOf("voice", VOICE_BUILDS, Feature.VOICE_TRANSCRIPTION),
			rangesOf("read", READ_AVATAR_BUILDS, Feature.READ_EVENTS),
			rangesOf("emoji", EMOJI_BUILDS, Feature.EMOJI_PRESERVE),
			rangesOf("clawbot", CLAWBOT_BUILDS, Feature.MARKDOWN));

	private static boolean isKnownExact(BuildId build) {
		for (List<VersionRange> list : ALL_FEATURE_RANGES) {
			for (VersionRange range : list) if (range.matches(build)) return true;
		}
		return false;
	}

	@Override @NonNull
	public SupportReport report(@Nullable BuildId build) {
		try {
			EnumMap<Feature, Capability> capabilities = new EnumMap<>(Feature.class);
			for (Feature feature : Feature.values()) capabilities.put(feature, capability(feature, build));
			boolean exact = build != null && isKnownExact(build);
			return new SupportReport(ADAPTER_ID, build, false, exact, null, capabilities);
		} catch (Throwable failure) {
			return SupportReport.genericOnly(ADAPTER_ID, build, failure.getClass().getSimpleName());
		}
	}

	/** Package/version constants shared with the adapter descriptor. */
	public static String packageName() {
		return PACKAGE;
	}

	private static final class Build {
		final String versionName;
		final long versionCode;
		Build(String versionName, long versionCode) {
			this.versionName = versionName;
			this.versionCode = versionCode;
		}
	}
}
