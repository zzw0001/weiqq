package io.github.imnotify.app

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import io.github.imnotify.core.config.ModuleSettings
import io.github.imnotify.core.media.ImagePolicy

/**
 * Compose-facing settings store.
 *
 * Values are mirrored into a snapshot state map before being written to disk, so a tap always
 * updates the UI immediately and recomposes every composable reading the key. Disk/RemotePreferences
 * sync happens through RemotePreferenceBridge; external preference changes (e.g. remote sync on
 * bind) reload the map so the UI stays in sync.
 */
class SettingsRepository(val bridge: RemotePreferenceBridge) {
	private val state = mutableStateMapOf<String, Any>()

	private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		if (key == null) reload() else syncKey(key)
	}

	init {
		ensureUiDefaults()
		reload()
		bridge.local.registerOnSharedPreferenceChangeListener(listener)
	}

	private fun ensureUiDefaults() {
		val editor = bridge.local.edit()
		var changed = false
		if (!bridge.local.contains(ModuleSettings.KEY_MODULE_ENABLED)) {
			editor.putBoolean(ModuleSettings.KEY_MODULE_ENABLED, true)
			changed = true
		}
		if (!bridge.local.contains(ModuleSettings.KEY_DYNAMIC_COLOR)) {
			editor.putBoolean(ModuleSettings.KEY_DYNAMIC_COLOR, false)
			changed = true
		}
		if (!bridge.local.contains(ModuleSettings.KEY_THEME_MODE)) {
			editor.putString(ModuleSettings.KEY_THEME_MODE, "system")
			changed = true
		}
		if (changed) editor.apply()
	}

	private fun reload() {
		val all = bridge.local.all
		state.clear()
		for ((key, value) in all) {
			if (value is Boolean || value is String) state[key] = value
		}
	}

	private fun syncKey(key: String) {
		when (val value = bridge.local.all[key]) {
			null -> state.remove(key)
			is Boolean -> state[key] = value
			is String -> state[key] = value
		}
	}

	fun bool(key: String): Boolean {
		return state[key] as? Boolean ?: ModuleSettings.defaultValue(key)
	}

	fun setBool(key: String, value: Boolean) {
		state[key] = value // update snapshot state first: tap feedback never waits for disk/remote sync
		bridge.local.edit().putBoolean(key, value).apply()
	}

	fun string(key: String, fallback: String): String {
		return state[key] as? String ?: fallback
	}

	fun setString(key: String, value: String) {
		state[key] = value
		bridge.local.edit().putString(key, value).apply()
	}

	fun imageWaitMillis(): Int {
		val stored = state[ModuleSettings.PREF_IMAGE_WAIT_MS] as? String
		return ImagePolicy.waitMillis(stored)
	}

	fun setImageWaitMillis(value: Int) {
		val clamped = value.coerceIn(ImagePolicy.MIN_WAIT_MS, ImagePolicy.MAX_WAIT_MS)
		state[ModuleSettings.PREF_IMAGE_WAIT_MS] = clamped.toString()
		bridge.local.edit().putString(ModuleSettings.PREF_IMAGE_WAIT_MS, clamped.toString()).apply()
	}

	fun qqImageWaitMillis(): Int {
		val stored = state[ModuleSettings.PREF_QQ_IMAGE_WAIT_MS] as? String
		return ImagePolicy.waitMillis(stored)
	}

	fun setQqImageWaitMillis(value: Int) {
		val clamped = value.coerceIn(ImagePolicy.MIN_WAIT_MS, ImagePolicy.MAX_WAIT_MS)
		state[ModuleSettings.PREF_QQ_IMAGE_WAIT_MS] = clamped.toString()
		bridge.local.edit().putString(ModuleSettings.PREF_QQ_IMAGE_WAIT_MS, clamped.toString()).apply()
	}
}
