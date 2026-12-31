package com.oasisfeng.nevo.decorators.wechat;

/**
 * Pure version gate for WeChat Moments ad blocking.
 *
 * <p>WeChat 8.0.81 (3240) changed the ad close flow: the old "广告" label and id anchors vanished
 * and the terminal action became a visible/clickable "直接关闭" button. New-anchor matching is
 * therefore enabled only for that exact verified build. Verified 8.0.80 builds additionally get
 * the native {@code SnsInfo.isAd()} bind filter. Older/unlisted builds keep the conservative
 * label-only path; unknown newer builds fail closed so we never guess at an untested UI.
 */
final class MomentsAdBlockPolicy {
	static final String NEW_ANCHOR_VERSION = "8.0.81";
	static final long NEW_ANCHOR_CODE = 3240L;

	static final class Plan {
		final boolean allowed;
		final boolean legacyAnchors;
		final boolean nativeBindFilter;
		final boolean newAnchors;

		Plan(boolean allowed, boolean legacyAnchors, boolean nativeBindFilter, boolean newAnchors) {
			this.allowed = allowed;
			this.legacyAnchors = legacyAnchors;
			this.nativeBindFilter = nativeBindFilter;
			this.newAnchors = newAnchors;
		}

		String summary() {
			return "allowed=" + allowed + " legacy=" + legacyAnchors
					+ " native=" + nativeBindFilter + " newAnchors=" + newAnchors;
		}
	}

	static final Plan DISABLED = new Plan(false, false, false, false);
	private static final Plan LEGACY_ONLY = new Plan(true, true, false, false);
	private static final Plan LEGACY_AND_NATIVE = new Plan(true, true, true, false);
	private static final Plan NEW_ANCHORS = new Plan(true, true, true, true);

	private MomentsAdBlockPolicy() {}

	static Plan forVersion(String versionName, long versionCode) {
		if (versionName == null || versionCode <= 0) return DISABLED;
		if (NEW_ANCHOR_VERSION.equals(versionName) && versionCode == NEW_ANCHOR_CODE) return NEW_ANCHORS;
		if ("8.0.80".equals(versionName)
				&& (versionCode == 3200L || versionCode == 3202L || versionCode == 3220L)) {
			return LEGACY_AND_NATIVE;
		}
		// Older builds keep the pre-8.0.81 label logic. Never enable the new flow on unverified builds.
		if (versionCode <= 3220L) return LEGACY_ONLY;
		// Unknown / newer builds: fail closed instead of guessing and mis-touching normal Moments rows.
		return DISABLED;
	}
}
