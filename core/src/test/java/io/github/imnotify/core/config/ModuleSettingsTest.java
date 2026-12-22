package io.github.imnotify.core.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

public class ModuleSettingsTest {
	@Test public void defaultsKeepUpstreamWeChatBehaviourAndConservativeQqDefaults() {
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_ENABLED));
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_VOICE_TRANSCRIBE));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_IMAGE_PREVIEW));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_IMAGE_PREVIEW_LARGE));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_MARKDOWN));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENABLED));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_IMAGE_PREVIEW));
		for (String key : ModuleSettings.WECHAT_ENHANCE_KEYS)
			assertFalse("enhancement must default off: " + key, ModuleSettings.defaultValue(key));
		for (String key : ModuleSettings.QQ_ENHANCE_KEYS) {
			if (ModuleSettings.KEY_QQ_ENHANCE_PLUS_MENU.equals(key)) continue;
			assertFalse("QQ enhancement must default off: " + key, ModuleSettings.defaultValue(key));
		}
		assertTrue(ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_PLUS_MENU));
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
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_HIDE_QQ_SHOW));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_SLIM_FAVORITE));
	}

	@Test public void schema20AddsQqBatch3KeysWithoutOverwritingStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE, true);
		old.put(ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 19);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE));
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK));
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT));
	}

	@Test public void schema21AddsQqAlbumAndRedirectKeysWithoutOverwritingStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 20);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT));
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_AUTO_ORIGINAL));
		assertTrue(ModuleSettings.isStringKey(ModuleSettings.KEY_QQ_DOWNLOAD_REDIRECT_DIR));
		assertTrue(ModuleSettings.isStringKey(ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT_DIR));
	}

	@Test public void schema22AddsQqChatVoiceSwitchWithoutOverwritingStoredChoices() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 21);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT));
		assertEquals(Boolean.FALSE,
				ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT));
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
		assertEquals(Boolean.FALSE,
				migrated.get(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT));
		assertEquals(Boolean.FALSE,
				ModuleSettings.defaultValue(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT));
	}

	@Test public void schema25RemovesDeletedQqQuickReplyMarkdownAndSwipeReadKeys() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put("QQDecorator.quick_reply", true);
		old.put("QQDecorator.markdown", true);
		old.put("QQDecorator.swipe_to_read", true);
		old.put(ModuleSettings.KEY_QQ_ENABLED, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 24);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENABLED));
		assertFalse(migrated.containsKey("QQDecorator.quick_reply"));
		assertFalse(migrated.containsKey("QQDecorator.markdown"));
		assertFalse(migrated.containsKey("QQDecorator.swipe_to_read"));
	}

	@Test public void schema27RemovesObsoleteWeChatQuickReplyKey() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put("WeChatDecorator.quick_reply", true);
		old.put(ModuleSettings.KEY_ENABLED, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 26);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_ENABLED));
		assertFalse(migrated.containsKey("WeChatDecorator.quick_reply"));
		assertEquals(27, ModuleSettings.CURRENT_SCHEMA_VERSION);
	}

	@Test public void schema26AddsPlusMenuEntryDefaultOnWithoutOverwritingStoredChoice() {
		Map<String, Boolean> old = new LinkedHashMap<>();
		old.put(ModuleSettings.KEY_QQ_ENABLED, true);
		old.put(ModuleSettings.KEY_QQ_ENHANCE_PLUS_MENU, false);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(old, 25);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_QQ_ENABLED));
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_ENHANCE_PLUS_MENU));
		Map<String, Boolean> fresh = ModuleSettings.migratedLocalValues(new LinkedHashMap<>(), 25);
		assertEquals(Boolean.TRUE, fresh.get(ModuleSettings.KEY_QQ_ENHANCE_PLUS_MENU));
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
		assertEquals(Boolean.FALSE, migrated.get(ModuleSettings.KEY_QQ_IMAGE_PREVIEW));
		Map<String, Boolean> fresh = ModuleSettings.migratedLocalValues(new LinkedHashMap<>(), 1);
		assertEquals(Boolean.FALSE, fresh.get(ModuleSettings.KEY_IMAGE_PREVIEW));
		assertEquals(Boolean.FALSE, fresh.get(ModuleSettings.KEY_MARKDOWN));
	}
}
