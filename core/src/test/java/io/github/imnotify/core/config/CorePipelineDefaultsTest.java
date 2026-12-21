package io.github.imnotify.core.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

/** Locks the opt-in default of the experimental core pipeline and the current schema migration. */
public class CorePipelineDefaultsTest {
	@Test public void corePipelineAndLegacyLargeFlagStayConservativeByDefault() {
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_CORE_PIPELINE));
		assertFalse(ModuleSettings.defaultValue(ModuleSettings.KEY_IMAGE_PREVIEW_LARGE));
		assertEquals(25, ModuleSettings.CURRENT_SCHEMA_VERSION);
	}

	@Test public void schema17MigrationAddsCorePipelineFalseWithoutOverwritingChoice() {
		Map<String, Boolean> stored = new LinkedHashMap<>();
		stored.put(ModuleSettings.KEY_CORE_PIPELINE, true);
		Map<String, Boolean> migrated = ModuleSettings.migratedLocalValues(stored, 17);
		assertEquals(Boolean.TRUE, migrated.get(ModuleSettings.KEY_CORE_PIPELINE));
		Map<String, Boolean> fresh = ModuleSettings.migratedLocalValues(new LinkedHashMap<>(), 17);
		assertEquals(Boolean.FALSE, fresh.get(ModuleSettings.KEY_CORE_PIPELINE));
	}
}
