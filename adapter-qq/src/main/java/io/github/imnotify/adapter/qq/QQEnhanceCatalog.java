package io.github.imnotify.adapter.qq;

import java.util.ArrayList;
import java.util.List;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.EnhancePlugin;
import io.github.imnotify.core.enhance.EnhanceRisk;
import io.github.imnotify.core.enhance.PluginContext;
import io.github.imnotify.core.enhance.ProcessScope;

/** Descriptor catalog for QQ enhancement plugins (batch 2: QQ Show, AI egg, drawer, sidebar). */
final class QQEnhanceCatalog {
	interface Installer {
		void install(PluginContext context, String key) throws Throwable;
	}

	private QQEnhanceCatalog() {}

	static List<EnhancePlugin> plugins() {
		final List<EnhancePlugin> out = new ArrayList<>();
		add(out, ModuleSettings.KEY_QQ_ENHANCE_HIDE_QQ_SHOW,
				QQEnhanceProfile.ID_HIDE_QQ_SHOW, EnhanceRisk.LOW, ProcessScope.MAIN,
				HideQqShowHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_BLOCK_AI_EGG_ANIMATION,
				QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION, EnhanceRisk.LOW, ProcessScope.MAIN,
				BlockAiEggAnimationHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER,
				QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER, EnhanceRisk.LOW, ProcessScope.MAIN,
				DisableRightDrawerHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_SLIM_SIDEBAR,
				QQEnhanceProfile.ID_SLIM_SIDEBAR, EnhanceRisk.LOW, ProcessScope.MAIN,
				SimplifySidebarHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE,
				QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, EnhanceRisk.MEDIUM, ProcessScope.ALL,
				DisableHotUpdateHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT,
				QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT, EnhanceRisk.LOW, ProcessScope.ALL,
				SkipQrLoginWaitHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK,
				QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK, EnhanceRisk.MEDIUM, ProcessScope.MAIN,
				RemoveQrLoginCheckHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_AUTO_ORIGINAL,
				QQEnhanceProfile.ID_AUTO_ORIGINAL, EnhanceRisk.LOW, ProcessScope.MAIN,
				AutoOriginalImageHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT,
				QQEnhanceProfile.ID_DOWNLOAD_REDIRECT, EnhanceRisk.MEDIUM, ProcessScope.MAIN,
				DownloadRedirectHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT,
				QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT, EnhanceRisk.LOW, ProcessScope.MAIN,
				ChatVoiceToTextHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_PLUS_MENU,
				QQEnhanceProfile.ID_PLUS_MENU, EnhanceRisk.LOW, ProcessScope.MAIN,
				PlusMenuEntryHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_MULTI_SELECT_RECALL,
				QQEnhanceProfile.ID_MULTI_SELECT_RECALL, EnhanceRisk.HIGH, ProcessScope.MAIN,
				MultiSelectRecallHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE,
				QQEnhanceProfile.ID_ANTI_REVOKE, EnhanceRisk.HIGH, ProcessScope.ALL,
				AntiRevokeHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC,
				QQEnhanceProfile.ID_FLASH_PIC, EnhanceRisk.HIGH, ProcessScope.MAIN,
				FlashPicHook::install);
		add(out, ModuleSettings.KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT,
				QQEnhanceProfile.ID_DISABLE_CRASH_REPORT, EnhanceRisk.MEDIUM, ProcessScope.ALL,
				DisableCrashReportHook::install);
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

		CatalogPlugin(String key, String id, EnhanceRisk risk, ProcessScope scope,
				Installer installer) {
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
			installer.install(context, key);
		}
	}
}
