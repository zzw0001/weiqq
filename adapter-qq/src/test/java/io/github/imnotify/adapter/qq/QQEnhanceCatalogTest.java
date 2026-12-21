package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.EnhancePlugin;
import io.github.imnotify.core.enhance.EnhanceRisk;
import io.github.imnotify.core.enhance.ProcessScope;

public class QQEnhanceCatalogTest {
	@Test public void batch2CatalogIsConservativeAndRegistryGated() {
		final List<EnhancePlugin> plugins = QQEnhanceCatalog.plugins();
		assertEquals(4, plugins.size());
		final Set<String> keys = new HashSet<>();
		for (EnhancePlugin plugin : plugins) {
			assertTrue("duplicate key " + plugin.key(), keys.add(plugin.key()));
			assertFalse(plugin.pending());
			assertEquals(EnhanceRisk.LOW, plugin.risk());
			assertEquals(ProcessScope.MAIN, plugin.processScope());
			assertFalse("enhancement must default off: " + plugin.key(),
					ModuleSettings.defaultValue(plugin.key()));
			assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L, plugin.id()));
			assertFalse(QQVersionRegistry.supportsEnhance("9.2.70", 13351L, plugin.id()));
			assertFalse(QQVersionRegistry.supportsEnhance("9.2.71", 13350L, plugin.id()));
		}
		assertEquals(new HashSet<>(Arrays.asList(ModuleSettings.QQ_ENHANCE_KEYS)), keys);
	}
}
