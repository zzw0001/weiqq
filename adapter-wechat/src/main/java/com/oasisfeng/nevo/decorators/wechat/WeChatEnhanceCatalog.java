package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.EnhancePlugin;
import io.github.imnotify.core.enhance.EnhanceRisk;
import io.github.imnotify.core.enhance.PluginContext;
import io.github.imnotify.core.enhance.ProcessScope;

/**
 * Descriptor catalog for WeChat enhancement plugins. Entries without an installer are metadata-only
 * skeletons: the manager reports them as pending and never loads their future implementation class.
 */
final class WeChatEnhanceCatalog {
	interface Installer {
		void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable;
	}

	private WeChatEnhanceCatalog() {}

	static List<EnhancePlugin> plugins() {
		final List<EnhancePlugin> out = new ArrayList<>();
		// Chat — implemented
		add(out, ModuleSettings.KEY_WX_AUTO_ORIGINAL, "auto_original", EnhanceRisk.LOW, ProcessScope.MAIN,
				AutoOriginalImageHook::install);
		add(out, ModuleSettings.KEY_WX_ANTI_REVOKE, "anti_revoke", EnhanceRisk.HIGH, ProcessScope.ALL,
				AntiRevokeHook::install);
		// Chat — implemented
		add(out, ModuleSettings.KEY_WX_CHAT_VOICE_TO_TEXT, "chat_voice_to_text", EnhanceRisk.MEDIUM, ProcessScope.MAIN,
				ChatVoiceToTextHook::install);
		add(out, ModuleSettings.KEY_WX_UNLIMITED_IMAGE, "unlimited_image_send", EnhanceRisk.MEDIUM, ProcessScope.MAIN,
				MediaCountLimitHook::install);
		add(out, ModuleSettings.KEY_WX_SWIPE_QUOTE, "swipe_quote", EnhanceRisk.MEDIUM, ProcessScope.MAIN,
				SwipeQuoteHook::install);
		add(out, ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT, "download_redirect", EnhanceRisk.MEDIUM, ProcessScope.MAIN,
				DownloadRedirectHook::install);
		// Moments / official accounts — pending
		add(out, ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS, "moments_block_ads", EnhanceRisk.LOW, ProcessScope.MAIN,
				MomentsAdBlockHook::install);
		add(out, ModuleSettings.KEY_WX_MOMENTS_BLOCK_PLAY, "moments_block_play", EnhanceRisk.LOW, ProcessScope.MAIN,
				DisableMomentsAutoPlayHook::install);
		add(out, ModuleSettings.KEY_WX_MOMENTS_PREVENT_DELETE, "moments_prevent_delete", EnhanceRisk.MEDIUM, ProcessScope.ALL,
				MomentsPreventDeleteHook::install);
		add(out, ModuleSettings.KEY_WX_BLOCK_MP_ADS, "block_mp_ads", EnhanceRisk.LOW, ProcessScope.MAIN,
				OfficialAccountAdBlockHook::install);
		// Ads / UI — pending
		add(out, ModuleSettings.KEY_WX_BLOCK_GLOBAL_ADS, "block_global_ads", EnhanceRisk.LOW, ProcessScope.MAIN,
				MiniProgramEmbeddedAdsHook::install);
		add(out, ModuleSettings.KEY_WX_BLOCK_SPLASH_ADS, "block_splash_ads", EnhanceRisk.LOW, ProcessScope.MAIN,
				MiniProgramSplashAdHook::install);
		add(out, ModuleSettings.KEY_WX_SLIM_ME_PAGE, "slim_me_page", EnhanceRisk.LOW, ProcessScope.MAIN,
				SlimMePageHook::install);
		// System / security
		add(out, ModuleSettings.KEY_WX_DISABLE_HOT_UPDATE, "disable_hot_update", EnhanceRisk.MEDIUM, ProcessScope.MAIN,
				DisableHotUpdateHook::install);
		add(out, ModuleSettings.KEY_WX_BLOCK_AUTO_BRIGHTNESS, "block_auto_brightness", EnhanceRisk.LOW, ProcessScope.MAIN,
				BlockAutoBrightnessHook::install);
		return out;
	}

	private static void add(List<EnhancePlugin> out, String key, String id, EnhanceRisk risk,
			ProcessScope scope, Installer installer) {
		out.add(new CatalogPlugin(key, id, risk, scope, installer));
	}

	private static final class CatalogPlugin implements EnhancePlugin {
		private final String key, id;
		private final EnhanceRisk risk;
		private final ProcessScope scope;
		private final Installer installer;

		CatalogPlugin(String key, String id, EnhanceRisk risk, ProcessScope scope, Installer installer) {
			this.key = key;
			this.id = id;
			this.risk = risk;
			this.scope = scope;
			this.installer = installer;
		}

		@Override public String key() { return key; }
		@Override public String id() { return id; }
		@Override public EnhanceRisk risk() { return risk; }
		@Override public ProcessScope processScope() { return scope; }
		@Override public boolean pending() { return installer == null; }

		@Override public void install(PluginContext context) throws Throwable {
			if (installer == null) return;
			installer.install(context.adapter(), context.preferences(), key);
		}
	}
}
