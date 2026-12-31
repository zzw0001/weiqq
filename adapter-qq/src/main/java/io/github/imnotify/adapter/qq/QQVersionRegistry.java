package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.imnotify.core.adapter.Feature;
import io.github.imnotify.core.adapter.VersionRange;

/**
 * QQ exact-version registry. Only APK-verified versionName + versionCode entries are registered.
 * QQ 9.2.70 (13350): notification enhancement, internal text reply through
 * IMsgSendHelper.sendText(peerUid, chatType, content), and notification image preview /
 * non-original compressed-thumb fetch through the kernel msg service. The media profile validates
 * every runtime signature before any host-internal call; any mismatch degrades to the original
 * notification.
 */
public final class QQVersionRegistry {
	private static final Map<String, List<VersionRange>> RANGES = new LinkedHashMap<>();
	private static final Map<String, Set<String>> ENHANCE_FEATURES = new LinkedHashMap<>();

	static {
		final EnumSet<Feature> notificationFeatures = EnumSet.of(
				Feature.NOTIFICATION_ENHANCEMENT,
				Feature.DIRECT_REPLY,
				Feature.IMAGE_PREVIEW,
				Feature.NORMAL_IMAGE_FETCH);
		RANGES.put("9.2.70/13350", Collections.singletonList(new VersionRange(
				"QQ 9.2.70 notification core", "9.2.70", 13350L, 13350L, notificationFeatures)));
		ENHANCE_FEATURES.put("9.2.70/13350", Collections.unmodifiableSet(new LinkedHashSet<>(
				Arrays.asList(QQEnhanceProfile.ID_HIDE_QQ_SHOW,
						QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION,
						QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER,
						QQEnhanceProfile.ID_SLIM_SIDEBAR,
						QQEnhanceProfile.ID_DISABLE_HOT_UPDATE,
						QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT,
						QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK,
						QQEnhanceProfile.ID_AUTO_ORIGINAL,
						QQEnhanceProfile.ID_DOWNLOAD_REDIRECT,
						QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT,
						QQEnhanceProfile.ID_PLUS_MENU,
						QQEnhanceProfile.ID_MULTI_SELECT_RECALL,
						QQEnhanceProfile.ID_ANTI_REVOKE,
						QQEnhanceProfile.ID_FLASH_PIC,
						QQEnhanceProfile.ID_DISABLE_CRASH_REPORT))));
	}

	private QQVersionRegistry() {}

	@NonNull public static List<VersionRange> rangesFor(@NonNull Feature feature) {
		List<VersionRange> result = new ArrayList<>();
		for (Map.Entry<String, List<VersionRange>> entry : RANGES.entrySet()) {
			for (VersionRange range : entry.getValue()) if (range.covers(feature)) result.add(range);
		}
		return Collections.unmodifiableList(result);
	}

	@NonNull public static List<VersionRange> allRanges() {
		List<VersionRange> result = new ArrayList<>();
		for (List<VersionRange> list : RANGES.values()) result.addAll(list);
		return Collections.unmodifiableList(result);
	}

	/** True only when an APK-verified registry entry matches both versionName and versionCode. */
	public static boolean matches(@Nullable String versionName, long versionCode, @NonNull Feature feature) {
		if (versionName == null) return false;
		for (VersionRange range : rangesFor(feature)) {
			if (range.versionName.equals(versionName)
					&& versionCode >= range.minVersionCode && versionCode <= range.maxVersionCode) return true;
		}
		return false;
	}

	public static boolean isEmpty() {
		return RANGES.isEmpty();
	}

	/** True only when this exact build profile registered the QQ enhancement id. */
	public static boolean supportsEnhance(@Nullable String versionName, long versionCode,
			@NonNull String enhanceId) {
		if (versionName == null) return false;
		final Set<String> features = ENHANCE_FEATURES.get(versionName + "/" + versionCode);
		return features != null && features.contains(enhanceId);
	}
}
