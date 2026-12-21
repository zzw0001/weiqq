package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.imnotify.core.adapter.Feature;
import io.github.imnotify.core.adapter.VersionRange;

/**
 * QQ exact-version registry. Only APK-verified versionName + versionCode entries are registered.
 * QQ 9.2.70 (13350): verified notification structure + internal text reply through
 * IMsgSendHelper.sendText(peerUid, chatType, content) via the notification target captured from
 * MsgNotifyItem / RecentContactInfo.
 *
 * TODO(QQ): image preview / normal compressed image (thumbnail + cache/download entry) still need
 * a verified profile before being added here; read/recall/voice hooks are out of scope for now.
 */
public final class QQVersionRegistry {
	private static final Map<String, List<VersionRange>> RANGES = new LinkedHashMap<>();

	static {
		final EnumSet<Feature> replyFeatures = EnumSet.of(
				Feature.NOTIFICATION_ENHANCEMENT,
				Feature.DIRECT_REPLY,
				Feature.QUICK_REPLY);
		RANGES.put("9.2.70/13350", Collections.singletonList(new VersionRange(
				"QQ 9.2.70 notification reply", "9.2.70", 13350L, 13350L, replyFeatures)));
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
}
