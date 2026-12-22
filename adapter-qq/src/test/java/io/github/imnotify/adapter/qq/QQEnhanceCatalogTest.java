package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.EnhancePlugin;
import io.github.imnotify.core.enhance.EnhanceRisk;
import io.github.imnotify.core.enhance.ProcessScope;

public class QQEnhanceCatalogTest {
	@Test public void catalogIsConservativeAndRegistryGated() {
		final List<EnhancePlugin> plugins = QQEnhanceCatalog.plugins();
		assertEquals(15, plugins.size());
		final Map<String, EnhanceRisk> expectedRisk = new HashMap<>();
		expectedRisk.put(QQEnhanceProfile.ID_HIDE_QQ_SHOW, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_SLIM_SIDEBAR, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, EnhanceRisk.MEDIUM);
		expectedRisk.put(QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK, EnhanceRisk.MEDIUM);
		expectedRisk.put(QQEnhanceProfile.ID_AUTO_ORIGINAL, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_DOWNLOAD_REDIRECT, EnhanceRisk.MEDIUM);
		expectedRisk.put(QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_PLUS_MENU, EnhanceRisk.LOW);
		expectedRisk.put(QQEnhanceProfile.ID_MULTI_SELECT_RECALL, EnhanceRisk.HIGH);
		expectedRisk.put(QQEnhanceProfile.ID_ANTI_REVOKE, EnhanceRisk.HIGH);
		expectedRisk.put(QQEnhanceProfile.ID_FLASH_PIC, EnhanceRisk.HIGH);
		expectedRisk.put(QQEnhanceProfile.ID_DISABLE_CRASH_REPORT, EnhanceRisk.MEDIUM);
		final Map<String, ProcessScope> expectedScope = new HashMap<>();
		expectedScope.put(QQEnhanceProfile.ID_HIDE_QQ_SHOW, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_SLIM_SIDEBAR, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, ProcessScope.ALL);
		expectedScope.put(QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT, ProcessScope.ALL);
		expectedScope.put(QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_AUTO_ORIGINAL, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_DOWNLOAD_REDIRECT, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_PLUS_MENU, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_MULTI_SELECT_RECALL, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_ANTI_REVOKE, ProcessScope.ALL);
		expectedScope.put(QQEnhanceProfile.ID_FLASH_PIC, ProcessScope.MAIN);
		expectedScope.put(QQEnhanceProfile.ID_DISABLE_CRASH_REPORT, ProcessScope.ALL);

		final Set<String> keys = new HashSet<>();
		final Set<String> ids = new HashSet<>();
		for (EnhancePlugin plugin : plugins) {
			assertTrue("duplicate key " + plugin.key(), keys.add(plugin.key()));
			assertTrue("duplicate id " + plugin.id(), ids.add(plugin.id()));
			assertFalse(plugin.pending());
			assertEquals(expectedRisk.get(plugin.id()), plugin.risk());
			assertEquals(expectedScope.get(plugin.id()), plugin.processScope());
			if (plugin.risk() == EnhanceRisk.HIGH
					|| ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK.equals(plugin.key())) {
				assertFalse("high-risk enhancement must default off: " + plugin.key(),
						ModuleSettings.defaultValue(plugin.key()));
			} else {
				assertTrue("user-facing enhancement should default on: " + plugin.key(),
						ModuleSettings.defaultValue(plugin.key()));
			}
			assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L, plugin.id()));
			assertFalse(QQVersionRegistry.supportsEnhance("9.2.70", 13351L, plugin.id()));
			assertFalse(QQVersionRegistry.supportsEnhance("9.2.71", 13350L, plugin.id()));
		}
		assertEquals(new HashSet<>(Arrays.asList(ModuleSettings.QQ_ENHANCE_KEYS)), keys);
		assertEquals(expectedRisk.keySet(), ids);
	}
}
