package io.github.imnotify.core.config;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

import io.github.imnotify.core.media.ImagePolicy;

/**
 * Single source of truth for configuration keys, defaults and schema migrations. Shared by
 * the Compose UI (local storage + RemotePreferences sync) and every injected process.
 * WeChat keys intentionally keep the upstream names so the migrated decorator behaves identically.
 */
public final class ModuleSettings {
	public static final String GROUP = "settings";
	public static final String SCHEMA_VERSION_KEY = "settings_schema_version";
	public static final int CURRENT_SCHEMA_VERSION = 31;

	// Global / UI-only.
	public static final String KEY_MODULE_ENABLED = "module.enabled";
	public static final String KEY_THEME_MODE = "ui.theme_mode";            // system | light | dark
	public static final String KEY_DYNAMIC_COLOR = "ui.dynamic_color";

	// WeChat (names preserved from NevolutionXposed 3.9.0 / schema 16).
	public static final String KEY_ENABLED = "WeChatDecorator.enabled";
	public static final String KEY_VOICE_TRANSCRIBE = "WeChatDecorator.voice_auto_transcribe";
	public static final String KEY_PHYSICAL_KEYBOARD_ENTER_IME = "WeChatDecorator.physical_keyboard_enter_ime";
	public static final String KEY_CLAWBOT_FORWARD = "WeChatDecorator.clawbot_forward";
	public static final String KEY_IMAGE_PREVIEW = "WeChatDecorator.image_preview";
	public static final String KEY_IMAGE_PREVIEW_LARGE = "WeChatDecorator.image_preview_large";
	public static final String KEY_MARKDOWN = "WeChatDecorator.markdown";
	public static final String KEY_PRESERVE_EMOJI = "WeChatDecorator.preserve_emoji";
	public static final String PREF_IMAGE_WAIT_MS = "WeChatDecorator.image_preview_wait_ms";
	/** Experimental migration switch: route WeChat chat cards through the shared core pipeline. */
	public static final String KEY_CORE_PIPELINE = "WeChatDecorator.core_pipeline";

	// WeChat extended enhancements (chat / moments / ads / system). All default off.
	public static final String KEY_WX_AUTO_ORIGINAL = "WeChatEnhance.auto_select_original";
	public static final String KEY_WX_CHAT_VOICE_TO_TEXT = "WeChatEnhance.chat_voice_to_text";
	public static final String KEY_WX_UNLIMITED_IMAGE = "WeChatEnhance.unlimited_image_send";
	public static final String KEY_WX_SWIPE_QUOTE = "WeChatEnhance.swipe_quote";
	public static final String KEY_WX_ANTI_REVOKE = "WeChatEnhance.anti_revoke";
	public static final String KEY_WX_DOWNLOAD_REDIRECT = "WeChatEnhance.download_redirect";
	public static final String KEY_WX_MOMENTS_BLOCK_ADS = "WeChatEnhance.moments_block_ads";
	public static final String KEY_WX_MOMENTS_BLOCK_PLAY = "WeChatEnhance.moments_block_play";
	public static final String KEY_WX_MOMENTS_PREVENT_DELETE = "WeChatEnhance.moments_prevent_delete";
	public static final String KEY_WX_BLOCK_MP_ADS = "WeChatEnhance.block_mp_ads";
	public static final String KEY_WX_BLOCK_GLOBAL_ADS = "WeChatEnhance.block_global_ads";
	public static final String KEY_WX_BLOCK_SPLASH_ADS = "WeChatEnhance.block_splash_ads";
	public static final String KEY_WX_SLIM_ME_PAGE = "WeChatEnhance.slim_me_page";
	public static final String KEY_WX_SLIM_ME_FAVORITES = "WeChatEnhance.slim_me_favorites";
	public static final String KEY_WX_SLIM_ME_MOMENTS = "WeChatEnhance.slim_me_moments";
	public static final String KEY_WX_SLIM_ME_FINDER = "WeChatEnhance.slim_me_finder";
	public static final String KEY_WX_SLIM_ME_CARDS = "WeChatEnhance.slim_me_cards";
	public static final String KEY_WX_SLIM_ME_EMOJI = "WeChatEnhance.slim_me_emoji";
	public static final String KEY_WX_DISABLE_HOT_UPDATE = "WeChatEnhance.disable_hot_update";
	public static final String KEY_WX_BLOCK_AUTO_BRIGHTNESS = "WeChatEnhance.block_auto_brightness";
	public static final String KEY_WX_DOWNLOAD_REDIRECT_DIR = "WeChatEnhance.download_redirect_dir";
	public static final String[] WECHAT_STRING_KEYS = {
			KEY_WX_DOWNLOAD_REDIRECT_DIR
	};

	public static final String[] WECHAT_SLIM_ME_KEYS = {
			KEY_WX_SLIM_ME_FAVORITES,
			KEY_WX_SLIM_ME_MOMENTS,
			KEY_WX_SLIM_ME_FINDER,
			KEY_WX_SLIM_ME_CARDS,
			KEY_WX_SLIM_ME_EMOJI
	};

	public static final String[] WECHAT_ENHANCE_KEYS = {
			KEY_WX_AUTO_ORIGINAL,
			KEY_WX_CHAT_VOICE_TO_TEXT,
			KEY_WX_UNLIMITED_IMAGE,
			KEY_WX_SWIPE_QUOTE,
			KEY_WX_ANTI_REVOKE,
			KEY_WX_DOWNLOAD_REDIRECT,
			KEY_WX_MOMENTS_BLOCK_ADS,
			KEY_WX_MOMENTS_BLOCK_PLAY,
			KEY_WX_MOMENTS_PREVENT_DELETE,
			KEY_WX_BLOCK_MP_ADS,
			KEY_WX_BLOCK_GLOBAL_ADS,
			KEY_WX_BLOCK_SPLASH_ADS,
			KEY_WX_SLIM_ME_PAGE,
			KEY_WX_DISABLE_HOT_UPDATE,
			KEY_WX_BLOCK_AUTO_BRIGHTNESS
	};

	// QQ notification core (conservative defaults).
	public static final String KEY_QQ_ENABLED = "QQDecorator.enabled";
	public static final String KEY_QQ_IMAGE_PREVIEW = "QQDecorator.image_preview";
	public static final String PREF_QQ_IMAGE_WAIT_MS = "QQDecorator.image_preview_wait_ms";

	// QQ extended enhancements (schemas 19/20). Master switches default off; sidebar item defaults
	// true so enabling "精简侧边栏" immediately hides the listed entries until the user opts out.
	public static final String KEY_QQ_ENHANCE_HIDE_QQ_SHOW = "QQEnhance.hide_qq_show";
	public static final String KEY_QQ_ENHANCE_BLOCK_AI_EGG_ANIMATION = "QQEnhance.block_ai_egg_animation";
	public static final String KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER = "QQEnhance.disable_right_drawer";
	public static final String KEY_QQ_ENHANCE_SLIM_SIDEBAR = "QQEnhance.slim_sidebar";
	public static final String KEY_QQ_ENHANCE_SLIM_ALBUM = "QQEnhance.slim_sidebar_album";
	public static final String KEY_QQ_ENHANCE_SLIM_FAVORITE = "QQEnhance.slim_sidebar_favorite";
	public static final String KEY_QQ_ENHANCE_SLIM_DOCUMENT = "QQEnhance.slim_sidebar_document";
	public static final String KEY_QQ_ENHANCE_SLIM_WALLET = "QQEnhance.slim_sidebar_wallet";
	public static final String KEY_QQ_ENHANCE_SLIM_VIP_IDENTITY = "QQEnhance.slim_sidebar_vip_identity";
	public static final String KEY_QQ_ENHANCE_SLIM_DECORATION = "QQEnhance.slim_sidebar_decoration";
	public static final String KEY_QQ_ENHANCE_SLIM_VIP_CARD = "QQEnhance.slim_sidebar_vip_card";
	public static final String KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE = "QQEnhance.disable_hot_update";
	public static final String KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT = "QQEnhance.skip_qr_login_wait";
	public static final String KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK = "QQEnhance.remove_qr_login_check";
	public static final String KEY_QQ_ENHANCE_AUTO_ORIGINAL = "QQEnhance.auto_original_image";
	public static final String KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT = "QQEnhance.download_redirect";
	public static final String KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT = "QQEnhance.chat_voice_to_text";
	public static final String KEY_QQ_ENHANCE_MULTI_SELECT_RECALL = "QQEnhance.multi_select_recall";
	public static final String KEY_QQ_ENHANCE_ANTI_REVOKE = "QQEnhance.anti_revoke";
	public static final String KEY_QQ_ENHANCE_FLASH_PIC = "QQEnhance.flash_pic";
	public static final String KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT = "QQEnhance.disable_crash_report";
	public static final String KEY_QQ_DOWNLOAD_REDIRECT_DIR = "QQEnhance.download_redirect_dir";
	public static final String[] QQ_STRING_KEYS = {
			KEY_QQ_DOWNLOAD_REDIRECT_DIR
	};
	public static final String[] STRING_KEYS = {
			KEY_WX_DOWNLOAD_REDIRECT_DIR,
			KEY_QQ_DOWNLOAD_REDIRECT_DIR
	};

	public static final String[] QQ_ENHANCE_KEYS = {
			KEY_QQ_ENHANCE_HIDE_QQ_SHOW,
			KEY_QQ_ENHANCE_BLOCK_AI_EGG_ANIMATION,
			KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER,
			KEY_QQ_ENHANCE_SLIM_SIDEBAR,
			KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE,
			KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT,
			KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK,
			KEY_QQ_ENHANCE_AUTO_ORIGINAL,
			KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT,
			KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT,
			KEY_QQ_ENHANCE_MULTI_SELECT_RECALL,
			KEY_QQ_ENHANCE_ANTI_REVOKE,
			KEY_QQ_ENHANCE_FLASH_PIC,
			KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT
	};

	public static final String[] QQ_SLIM_SIDEBAR_KEYS = {
			KEY_QQ_ENHANCE_SLIM_ALBUM,
			KEY_QQ_ENHANCE_SLIM_FAVORITE,
			KEY_QQ_ENHANCE_SLIM_DOCUMENT,
			KEY_QQ_ENHANCE_SLIM_WALLET,
			KEY_QQ_ENHANCE_SLIM_VIP_IDENTITY,
			KEY_QQ_ENHANCE_SLIM_DECORATION,
			KEY_QQ_ENHANCE_SLIM_VIP_CARD
	};

	public static final String[] BOOLEAN_KEYS = {
			KEY_ENABLED,
			KEY_IMAGE_PREVIEW,
			KEY_IMAGE_PREVIEW_LARGE,
			KEY_MARKDOWN,
			KEY_PRESERVE_EMOJI,
			KEY_VOICE_TRANSCRIBE,
			KEY_PHYSICAL_KEYBOARD_ENTER_IME,
			KEY_CLAWBOT_FORWARD,
			KEY_CORE_PIPELINE,
			KEY_WX_AUTO_ORIGINAL,
			KEY_WX_CHAT_VOICE_TO_TEXT,
			KEY_WX_UNLIMITED_IMAGE,
			KEY_WX_SWIPE_QUOTE,
			KEY_WX_ANTI_REVOKE,
			KEY_WX_DOWNLOAD_REDIRECT,
			KEY_WX_MOMENTS_BLOCK_ADS,
			KEY_WX_MOMENTS_BLOCK_PLAY,
			KEY_WX_MOMENTS_PREVENT_DELETE,
			KEY_WX_BLOCK_MP_ADS,
			KEY_WX_BLOCK_GLOBAL_ADS,
			KEY_WX_BLOCK_SPLASH_ADS,
			KEY_WX_SLIM_ME_PAGE,
			KEY_WX_SLIM_ME_FAVORITES,
			KEY_WX_SLIM_ME_MOMENTS,
			KEY_WX_SLIM_ME_FINDER,
			KEY_WX_SLIM_ME_CARDS,
			KEY_WX_SLIM_ME_EMOJI,
			KEY_WX_DISABLE_HOT_UPDATE,
			KEY_WX_BLOCK_AUTO_BRIGHTNESS,
			KEY_QQ_ENABLED,
			KEY_QQ_IMAGE_PREVIEW,
			KEY_QQ_ENHANCE_HIDE_QQ_SHOW,
			KEY_QQ_ENHANCE_BLOCK_AI_EGG_ANIMATION,
			KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER,
			KEY_QQ_ENHANCE_SLIM_SIDEBAR,
			KEY_QQ_ENHANCE_SLIM_ALBUM,
			KEY_QQ_ENHANCE_SLIM_FAVORITE,
			KEY_QQ_ENHANCE_SLIM_DOCUMENT,
			KEY_QQ_ENHANCE_SLIM_WALLET,
			KEY_QQ_ENHANCE_SLIM_VIP_IDENTITY,
			KEY_QQ_ENHANCE_SLIM_DECORATION,
			KEY_QQ_ENHANCE_SLIM_VIP_CARD,
			KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE,
			KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT,
			KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK,
			KEY_QQ_ENHANCE_AUTO_ORIGINAL,
			KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT,
			KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT,
			KEY_QQ_ENHANCE_MULTI_SELECT_RECALL,
			KEY_QQ_ENHANCE_ANTI_REVOKE,
			KEY_QQ_ENHANCE_FLASH_PIC,
			KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT
	};

	private static final String[] OBSOLETE_KEYS = {
			"WeChatDecorator.miui_fix",
			"WeChatDecorator.quick_reply",
			"MIUIDecorator.enabled",
			"MediaDecorator.enabled",
			"WeChatDecorator.hide_expanded_app_name",
			"WeChatDecorator.show_last_reply",
			"QQDecorator.quick_reply",
			"QQDecorator.markdown",
			"QQDecorator.swipe_to_read",
			"QQEnhance.plus_menu_entry",
			"QQDecorator.voice_auto_transcribe"
	};

	private ModuleSettings() {}

	public static boolean defaultValue(@Nullable String key) {
		if (key == null) return false;
		// App-level master switches default off; once an app is enabled its user-facing
		// features are already on, so only a host restart is needed to load the module.
		if (KEY_ENABLED.equals(key) || KEY_QQ_ENABLED.equals(key)) return false;
		// Hidden/experimental and safety-sensitive switches stay off by default.
		if (KEY_CORE_PIPELINE.equals(key) || KEY_IMAGE_PREVIEW_LARGE.equals(key)
				|| KEY_MARKDOWN.equals(key) || KEY_CLAWBOT_FORWARD.equals(key)
				|| KEY_PHYSICAL_KEYBOARD_ENTER_IME.equals(key)
				|| KEY_WX_ANTI_REVOKE.equals(key)
				// Moments ad-blocking interacts with WeChat's ad/close UI; keep it explicit opt-in.
				|| KEY_WX_MOMENTS_BLOCK_ADS.equals(key)
				|| KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK.equals(key)
				|| KEY_QQ_ENHANCE_MULTI_SELECT_RECALL.equals(key)
				|| KEY_QQ_ENHANCE_ANTI_REVOKE.equals(key)
				|| KEY_QQ_ENHANCE_FLASH_PIC.equals(key)) return false;
		if (KEY_VOICE_TRANSCRIBE.equals(key) || KEY_PRESERVE_EMOJI.equals(key)
				|| KEY_IMAGE_PREVIEW.equals(key) || KEY_QQ_IMAGE_PREVIEW.equals(key)) return true;
		for (String candidate : WECHAT_ENHANCE_KEYS) if (candidate.equals(key)) return true;
		for (String candidate : WECHAT_SLIM_ME_KEYS) if (candidate.equals(key)) return true;
		for (String candidate : QQ_ENHANCE_KEYS) if (candidate.equals(key)) return true;
		for (String candidate : QQ_SLIM_SIDEBAR_KEYS) if (candidate.equals(key)) return true;
		return false;
	}

	public static boolean readBoolean(@Nullable SharedPreferences preferences, @NonNull String key) {
		boolean fallback = defaultValue(key);
		if (preferences == null) return fallback;
		try {
			return preferences.getBoolean(key, fallback);
		} catch (ClassCastException invalidType) {
			return fallback;
		}
	}

	public static boolean isWeChatStringKey(@Nullable String key) {
		if (key == null) return false;
		for (String candidate : WECHAT_STRING_KEYS) if (candidate.equals(key)) return true;
		return false;
	}

	public static boolean isStringKey(@Nullable String key) {
		if (key == null) return false;
		for (String candidate : STRING_KEYS) if (candidate.equals(key)) return true;
		return false;
	}

	@NonNull public static String defaultString(@NonNull String key) {
		return "";
	}

	@NonNull public static String readString(@Nullable SharedPreferences preferences, @NonNull String key) {
		String fallback = defaultString(key);
		if (preferences == null) return fallback;
		try {
			String stored = preferences.getString(key, fallback);
			return stored == null ? fallback : stored;
		} catch (ClassCastException invalidType) {
			return fallback;
		}
	}

	public static int readImageWaitMillis(@Nullable SharedPreferences preferences) {
		String stored = null;
		if (preferences != null) {
			try { stored = preferences.getString(PREF_IMAGE_WAIT_MS, null); }
			catch (ClassCastException invalidType) { stored = null; }
		}
		return ImagePolicy.waitMillis(stored);
	}

	public static boolean writeImageWaitMillis(@NonNull SharedPreferences.Editor editor, @Nullable String value) {
		if (!ImagePolicy.isValidWaitMillis(value)) return false;
		editor.putString(PREF_IMAGE_WAIT_MS, Integer.toString(ImagePolicy.waitMillis(value)));
		return true;
	}

	public static int readQqImageWaitMillis(@Nullable SharedPreferences preferences) {
		String stored = null;
		if (preferences != null) {
			try { stored = preferences.getString(PREF_QQ_IMAGE_WAIT_MS, null); }
			catch (ClassCastException invalidType) { stored = null; }
		}
		return ImagePolicy.waitMillis(stored);
	}

	public static boolean writeQqImageWaitMillis(@NonNull SharedPreferences.Editor editor, @Nullable String value) {
		if (!ImagePolicy.isValidWaitMillis(value)) return false;
		editor.putString(PREF_QQ_IMAGE_WAIT_MS, Integer.toString(ImagePolicy.waitMillis(value)));
		return true;
	}

	/** True when at least one of the extended WeChat enhancement switches is enabled. */
	public static boolean anyEnhanceEnabled(@Nullable SharedPreferences preferences) {
		for (String key : WECHAT_ENHANCE_KEYS)
			if (readBoolean(preferences, key)) return true;
		return false;
	}

	/** Startup gates: disabled features skip class lookups, deoptimize and hook installation. */
	public record StartupFlags(boolean notification, boolean markdown, boolean preserveEmoji,
			boolean clawBot, boolean keyboard, boolean qqEnabled, boolean enhance) {
		public boolean anyWeChatHook() {
			return notification || clawBot || keyboard || enhance;
		}
	}

	public static StartupFlags readStartupFlags(@Nullable SharedPreferences preferences) {
		boolean notification = readBoolean(preferences, KEY_ENABLED);
		boolean markdown = notification && readBoolean(preferences, KEY_MARKDOWN);
		boolean preserveEmoji = notification && readBoolean(preferences, KEY_PRESERVE_EMOJI);
		boolean clawBot = readBoolean(preferences, KEY_CLAWBOT_FORWARD);
		boolean keyboard = readBoolean(preferences, KEY_PHYSICAL_KEYBOARD_ENTER_IME);
		boolean qq = readBoolean(preferences, KEY_QQ_ENABLED);
		boolean enhance = anyEnhanceEnabled(preferences);
		return new StartupFlags(notification, markdown, preserveEmoji, clawBot, keyboard, qq, enhance);
	}

	// ---------------------------------------------------------------------------------------
	// Synchronization between the companion app's local preferences and RemotePreferences.
	// ---------------------------------------------------------------------------------------

	public interface Storage {
		@Nullable Boolean getBoolean(String key);
		@Nullable String getString(String key);
		int getInt(String key, int fallback);
		void putBoolean(String key, boolean value);
		void putString(String key, @Nullable String value);
		void putInt(String key, int value);
		void remove(String key);
	}

	public static void migrateLocalDefaults(@NonNull SharedPreferences local) {
		int schemaVersion = local.getInt(SCHEMA_VERSION_KEY, 0);
		if (schemaVersion >= CURRENT_SCHEMA_VERSION) return;
		if (schemaVersion == 0 && !hasStoredPreferences(local)) return;
		final Map<String, Boolean> values;
		if (schemaVersion < 27) {
			// Schema 27: app master switches default off while user-facing features default on.
			// Apply the new baseline once so upgrades match a fresh install.
			values = new LinkedHashMap<>();
			for (String key : BOOLEAN_KEYS) values.put(key, defaultValue(key));
		} else {
			values = migratedLocalValues(readKnownBooleans(local), schemaVersion);
		}
		SharedPreferences.Editor editor = local.edit();
		for (Map.Entry<String, Boolean> entry : values.entrySet())
			editor.putBoolean(entry.getKey(), entry.getValue());
		for (String key : OBSOLETE_KEYS) editor.remove(key);
		if (!local.contains(PREF_IMAGE_WAIT_MS))
			editor.putString(PREF_IMAGE_WAIT_MS, Integer.toString(ImagePolicy.DEFAULT_WAIT_MS));
		if (!local.contains(PREF_QQ_IMAGE_WAIT_MS))
			editor.putString(PREF_QQ_IMAGE_WAIT_MS, Integer.toString(ImagePolicy.DEFAULT_WAIT_MS));
		editor.putInt(SCHEMA_VERSION_KEY, CURRENT_SCHEMA_VERSION);
		editor.apply();
	}

	private static boolean hasStoredPreferences(SharedPreferences preferences) {
		for (String key : BOOLEAN_KEYS) if (preferences.contains(key)) return true;
		for (String key : OBSOLETE_KEYS) if (preferences.contains(key)) return true;
		return preferences.contains(PREF_IMAGE_WAIT_MS) || preferences.contains(PREF_QQ_IMAGE_WAIT_MS);
	}

	public static Map<String, Boolean> readKnownBooleans(@Nullable SharedPreferences preferences) {
		Map<String, Boolean> values = new LinkedHashMap<>();
		if (preferences == null) return values;
		for (String key : BOOLEAN_KEYS) {
			if (preferences.contains(key)) {
				try { values.put(key, preferences.getBoolean(key, defaultValue(key))); }
				catch (ClassCastException ignored) {}
			}
		}
		return values;
	}

	public static Map<String, Boolean> merge(Map<String, Boolean> local, Map<String, Boolean> remote) {
		Map<String, Boolean> merged = new LinkedHashMap<>();
		for (String key : BOOLEAN_KEYS) {
			Boolean value = local.containsKey(key) ? local.get(key) : remote.get(key);
			merged.put(key, value != null ? value : defaultValue(key));
		}
		return merged;
	}

	public static Map<String, Boolean> migratedLocalValues(Map<String, Boolean> stored, int schemaVersion) {
		Map<String, Boolean> values = new LinkedHashMap<>(stored);
		applySchemaMigration(values, schemaVersion);
		return values;
	}

	public static void applySchemaMigration(Map<String, Boolean> values, int schemaVersion) {
		for (String key : OBSOLETE_KEYS) values.remove(key);
		if (schemaVersion < 2) values.put(KEY_IMAGE_PREVIEW, defaultValue(KEY_IMAGE_PREVIEW));
		if (schemaVersion < 4) values.put(KEY_IMAGE_PREVIEW_LARGE, defaultValue(KEY_IMAGE_PREVIEW_LARGE));
		if (schemaVersion < 5) values.put(KEY_MARKDOWN, defaultValue(KEY_MARKDOWN));
		if (schemaVersion < 7) values.putIfAbsent(KEY_PRESERVE_EMOJI, defaultValue(KEY_PRESERVE_EMOJI));
		values.putIfAbsent(KEY_CORE_PIPELINE, false);
		// Schema 17 introduces QQ settings; never overwrite a stored choice.
		values.putIfAbsent(KEY_QQ_ENABLED, false);
		values.putIfAbsent(KEY_QQ_IMAGE_PREVIEW, defaultValue(KEY_QQ_IMAGE_PREVIEW));
		// Schema 30 aligns the WeChat slim-me sub-options with user-facing default-on semantics.
		if (schemaVersion < 30) {
			for (String key : WECHAT_SLIM_ME_KEYS) values.put(key, defaultValue(key));
		}
		// Schema 31 turns the old default-on Moments ad-block baseline off once (opt-in feature).
		if (schemaVersion < 31) values.put(KEY_WX_MOMENTS_BLOCK_ADS, false);
		// Schema 19/20 introduce QQ enhancement switches; never overwrite a stored choice.
		for (String key : QQ_ENHANCE_KEYS) values.putIfAbsent(key, defaultValue(key));
		for (String key : QQ_SLIM_SIDEBAR_KEYS) values.putIfAbsent(key, defaultValue(key));
	}

	/** Merges both stores into each other with local values taking precedence (upstream semantics). */
	public static void synchronize(@NonNull SharedPreferences local, @NonNull SharedPreferences remote) {
		Map<String, Boolean> localValues = readKnownBooleans(local);
		Map<String, Boolean> remoteValues = readKnownBooleans(remote);
		Map<String, Boolean> merged = merge(localValues, remoteValues);
		int schemaVersion = Math.max(local.getInt(SCHEMA_VERSION_KEY, 0), remote.getInt(SCHEMA_VERSION_KEY, 0));
		applySchemaMigration(merged, schemaVersion);
		String localWait = readStoredString(local, PREF_IMAGE_WAIT_MS);
		String remoteWait = readStoredString(remote, PREF_IMAGE_WAIT_MS);
		String wait = Integer.toString(ImagePolicy.waitMillis(localWait != null ? localWait : remoteWait));
		String localQqWait = readStoredString(local, PREF_QQ_IMAGE_WAIT_MS);
		String remoteQqWait = readStoredString(remote, PREF_QQ_IMAGE_WAIT_MS);
		String qqWait = Integer.toString(ImagePolicy.waitMillis(localQqWait != null ? localQqWait : remoteQqWait));
		SharedPreferences.Editor localEditor = local.edit();
		SharedPreferences.Editor remoteEditor = remote.edit();
		for (Map.Entry<String, Boolean> entry : merged.entrySet()) {
			localEditor.putBoolean(entry.getKey(), entry.getValue());
			remoteEditor.putBoolean(entry.getKey(), entry.getValue());
		}
		localEditor.putString(PREF_IMAGE_WAIT_MS, wait);
		remoteEditor.putString(PREF_IMAGE_WAIT_MS, wait);
		localEditor.putString(PREF_QQ_IMAGE_WAIT_MS, qqWait);
		remoteEditor.putString(PREF_QQ_IMAGE_WAIT_MS, qqWait);
		for (String key : STRING_KEYS) {
			String localValue = readStoredString(local, key);
			String remoteValue = readStoredString(remote, key);
			String value = localValue != null ? localValue : (remoteValue != null ? remoteValue : defaultString(key));
			localEditor.putString(key, value);
			remoteEditor.putString(key, value);
		}
		for (String key : OBSOLETE_KEYS) {
			localEditor.remove(key);
			remoteEditor.remove(key);
		}
		localEditor.putInt(SCHEMA_VERSION_KEY, CURRENT_SCHEMA_VERSION);
		remoteEditor.putInt(SCHEMA_VERSION_KEY, CURRENT_SCHEMA_VERSION);
		localEditor.apply();
		remoteEditor.apply();
	}

	private static String readStoredString(SharedPreferences preferences, String key) {
		try { return preferences.getString(key, null); }
		catch (ClassCastException invalid) { return null; }
	}
}
