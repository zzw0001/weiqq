package io.github.imnotify.app

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.imnotify.core.config.ModuleSettings
import io.github.imnotify.core.enhance.HookFailure
import io.github.imnotify.core.enhance.HookFailureStore
import io.github.libxposed.service.XposedService

/**
 * Companion-app side of the configuration channel: device-protected local storage plus the
 * libxposed RemotePreferences group read by every injected process.
 */
class RemotePreferenceBridge(context: Context) : SharedPreferences.OnSharedPreferenceChangeListener {
	val local: SharedPreferences = context
		.createDeviceProtectedStorageContext()
		.getSharedPreferences(LOCAL_STORE, Context.MODE_PRIVATE)
	private val failureStore: HookFailureStore = HookFailureStore.forContext(context)

	@Volatile
	private var service: XposedService? = null

	init {
		ModuleSettings.migrateLocalDefaults(local)
		local.registerOnSharedPreferenceChangeListener(this)
	}

	@Synchronized
	fun bind(bound: XposedService) {
		service = bound
		try {
			ModuleSettings.synchronize(local, bound.getRemotePreferences(ModuleSettings.GROUP))
		} catch (failure: RuntimeException) {
			Log.e(TAG, "Unable to synchronize remote preferences", failure)
		}
	}

	@Synchronized
	fun unbind(dead: XposedService) {
		if (service === dead) service = null
	}

	fun hookFailures(): List<HookFailure> {
		return try {
			failureStore.read()
		} catch (failure: RuntimeException) {
			Log.e(TAG, "Unable to read hook failure records", failure)
			emptyList()
		}
	}

	fun clearHookFailures() {
		try {
			failureStore.clear()
		} catch (failure: RuntimeException) {
			Log.e(TAG, "Unable to clear hook failure records", failure)
		}
	}

	override fun onSharedPreferenceChanged(preferences: SharedPreferences, key: String?) {
		if (key == null) return
		val remoteService = service ?: return
		val isBoolean = ModuleSettings.BOOLEAN_KEYS.contains(key)
		val isImageWait = key == ModuleSettings.PREF_IMAGE_WAIT_MS
		val isQqImageWait = key == ModuleSettings.PREF_QQ_IMAGE_WAIT_MS
		val isString = ModuleSettings.isStringKey(key)
		if (!isBoolean && !isImageWait && !isQqImageWait && !isString) return // UI-only preferences stay local.
		try {
			val editor = remoteService.getRemotePreferences(ModuleSettings.GROUP).edit()
			if (isImageWait) {
				editor.putString(key, ModuleSettings.readImageWaitMillis(preferences).toString())
			} else if (isQqImageWait) {
				editor.putString(key, ModuleSettings.readQqImageWaitMillis(preferences).toString())
			} else if (isString) {
				editor.putString(key, ModuleSettings.readString(preferences, key))
			} else {
				editor.putBoolean(key, ModuleSettings.readBoolean(preferences, key))
			}
			editor.apply()
		} catch (failure: RuntimeException) {
			Log.e(TAG, "Unable to update remote preference $key", failure)
		}
	}

	companion object {
		private const val TAG = "ImNotify.Settings"
		private const val LOCAL_STORE = "imnotify_settings"
	}
}
