package io.github.imnotify.core.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

public class ModuleSettingsTest {
	@Test public void appMastersDefaultOffWhileUserFacingFeaturesDefaultOn() {
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_ENABLED));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENABLED));
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_VOICE_TRANSCRIBE));
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_IMAGE_PREVIEW));
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_IMAGE_PREVIEW));
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_PRESERVE_EMOJI));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_IMAGE_PREVIEW_LARGE));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_MARKDOWN));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_CORE_PIPELINE));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_WX_ANTI_REVOKE));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_MULTI_SELECT_RECALL));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK));
		for (String key : ModuleSettings.WECHAT_ENHANCE_KEYS) {
			if (ModuleSettings.KEY_WX_ANTI_REVOKE.equals(key)
					|| ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS.equals(key)) continue;
			assertTrue("WeChat feature should default on: " + key, ModuleSettings.defaultValue(key));
		}
		for (String key : ModuleSettings.QQ_ENHANCE_KEYS) {
			if (ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE.equals(key)
					|| ModuleSettings.KEY_QQ_ENHANCE_MULTI_SELECT_RECALL.equals(key)
					|| ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC.equals(key)
					|| ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK.equals(key)) continue;
			assertTrue("QQ feature should default on: " + key, ModuleSettings.defaultValue(key));
		}
		for (String key : ModuleSettings.WECHAT_SLIM_ME_KEYS)
			assertTrue("WeChat slim-me entry should default on: " + key, ModuleSettings.defaultValue(key));
		for (String key : ModuleSettings.QQ_SLIM_SIDEBAR_KEYS)
			assertTrue("QQ sidebar entry should default on: " + key, ModuleSettings.defaultValue(key));
	}

	@Test public void schema19AddsQqEnhanceKeysWithoutOverwritingStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER, true);
		old.put(ModuleSettings.KEY_QQ_ENHANCE_SLIM_ALBUM, false);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 18);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER));
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_SLIM_ALBUM));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_HIDE_QQ_SHOW));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_SLIM_FAVORITE));
	}

	@Test public void schema20AddsQqBatch3KeysWithoutOverwritingStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE, true);
		old.put(ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 19);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT));
	}

	@Test public void schema21AddsQqAlbumAndRedirectKeysWithoutOverwritingStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 20);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_AUTO_ORIGINAL));
		assertTrue(ModuleSettings.isStringKey(ModuleSettings.KEY_QQ_DOWNLOAD_REDIRECT_DIR));
		assertTrue(ModuleSettings.isStringKey(ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT_DIR));
	}

	@Test public void schema22AddsQqChatVoiceSwitchWithoutOverwritingStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 21);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT));
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT));
	}

	@Test public void schema23AddsHighRiskQqSwitchesDefaultOffAndPreserveStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 22);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE));
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_MULTI_SELECT_RECALL));
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC));
	}

	@Test public void schema24AddsCrashReportSwitchDefaultOffAndPreservesStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 23);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC));
		assertEquals(Boolean.TRUE,
				migrated.get(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT));
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT));
	}

	@Test public void schema25RemovesDeletedQqQuickReplyMarkdownAndSwipeReadKeys() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put("QQDecorator.quick_reply", true);
		old.put("WeChatDecorator.quick_reply", true);
		old.put("QQDecorator.markdown", true);
		old.put("QQDecorator.swipe_to_read", true);
		old.put(ModuleSettings.KEY_QQ_ENABLED, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 24);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENABLED));
		assertFalse(migrated.containsKey("QQDecorator.quick_reply"));
		assertFalse(migrated.containsKey("WeChatDecorator.quick_reply"));
		assertFalse(migrated.containsKey("QQDecorator.markdown"));
		assertFalse(migrated.containsKey("QQDecorator.swipe_to_read"));
	}

	@Test public void schema29DropsRemovedFeatureKeysAndPreservesStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENABLED, true);
		old.put("QQEnhance.plus_menu_entry", false);
		old.put("QQDecorator.voice_auto_transcribe", true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 28);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENABLED));
		assertFalse(migrated.containsKey("QQEnhance.plus_menu_entry"));
		assertFalse(migrated.containsKey("QQDecorator.voice_auto_transcribe"));
	}

	@Test public void schema30EnablesWeChatSlimMeDefaultsOnUpgrade() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_ENABLED, true);
		old.put(ModuleSettings.KEY_WX_SLIM_ME_FAVORITES, false);
		old.put(ModuleSettings.KEY_WX_SLIM_ME_MOMENTS, false);
		old.put(ModuleSettings.KEY_WX_SLIM_ME_FINDER, false);
		old.put(ModuleSettings.KEY_WX_SLIM_ME_CARDS, false);
		old.put(ModuleSettings.KEY_WX_SLIM_ME_EMOJI, false);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 29);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_ENABLED));
		for (String key : ModuleSettings.WECHAT_SLIM_ME_KEYS) {
			assertEquals("slim-me option should default on after upgrade: " + key,
					Boolean.TRUE, migrated.get(key));
		}
	}

	@Test public void schema31TurnsMomentsAdBlockOffForOldDefaultOnState() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_ENABLED, true);
		old.put(ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 30);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_ENABLED));
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS));
		// Once on schema 31, an explicit opt-in is preserved by later reads/migrations.
		Map<String, Boolean> explicit = new LinkedHashMap<>(migrated);
		explicit.put(ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS, true);
		assertEquals(Boolean.TRUE,
				ModuleSettings.migratedLocalValues(explicit, 31).get(ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS));
	}

	@Test public void mergePrefersLocalThenRemoteThenDefault() {
		Map<String, Boolean> local = new LinkedHashMap<>();
		local.put(ModuleSettings.KEY_ENABLED, false);
		local.put(ModuleSettings.KEY_MARKDOWN, true);
		Map<String, Boolean> remote = new LinkedHashMap<>();
		remote.put(ModuleSettings.KEY_ENABLED, true);
		remote.put(ModuleSettings.KEY_IMAGE_PREVIEW, true);
		Map<String, Boolean> merged = ModuleSettings.merge(local, remote);
		assertEquals(Boolean.FALSE, merged.get(ModuleSettings.KEY_ENABLED));
		assertEquals(Boolean.TRUE, merged.get(ModuleSettings.KEY_MARKDOWN));
		assertEquals(Boolean.TRUE, merged.get(ModuleSettings.KEY_IMAGE_PREVIEW));
		assertEquals(Boolean.FALSE, merged.get(ModuleSettings.KEY_IMAGE_PREVIEW_LARGE));
		assertEquals(Boolean.FALSE, merged.get(ModuleSettings.KEY_QQ_ENABLED));
		assertEquals(ModuleSettings.BOOLEAN_KEYS.length, merged.size());
	}

	@Test public void schemaMigrationPreservesUserChoicesAndAddsQqDefaults() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENABLED, true); // hypothetical stored choice must survive
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 16);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENABLED));
		assertFalse(migrated.containsKey("QQDecorator.quick_reply"));
		assertFalse(migrated.containsKey("WeChatDecorator.quick_reply"));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_IMAGE_PREVIEW));
		Map<String, Boolean> fresh = ModuleSettings.migratedLocalValues(new LinkedHashMap<>(), 1);
		assertEquals(Boolean.TRUE, fresh.get(ModuleSettings.KEY_IMAGE_PREVIEW));
		assertEquals(Boolean.FALSE, fresh.get(ModuleSettings.KEY_MARKDOWN));
	}
}
