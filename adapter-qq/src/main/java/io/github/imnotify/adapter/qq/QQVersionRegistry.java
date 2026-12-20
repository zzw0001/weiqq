package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.imnotify.core.adapter.Feature;
import io.github.imnotify.core.adapter.VersionRange;

/**
 * QQ exact-version registry. Deliberately EMPTY in phase 1: no QQ obfuscated class name or
 * method signature has been verified on a real APK yet. Every future entry must carry
 * versionName + versionCode + full runtime signature validation before it is added here.
 *
 * TODO(QQ): confirm with JADX + real device and register exact entries for:
 *  - reply receiver / RemoteInput result key / native reply PendingIntent route
 *  - message identity (server id, talker, sender) source
 *  - thumbnail path producer and normal compressed image downloader (never original)
 *  - optional read/recall/voice hooks
 */
public final class QQVersionRegistry {
	private static final Map<String, List<VersionRange>> RANGES = new LinkedHashMap<>();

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
