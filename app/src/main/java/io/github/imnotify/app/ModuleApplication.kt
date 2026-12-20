package io.github.imnotify.app

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

class ModuleApplication : Application(), XposedServiceHelper.OnServiceListener {
	lateinit var bridge: RemotePreferenceBridge
		private set
	lateinit var settings: SettingsRepository
		private set

	override fun onCreate() {
		super.onCreate()
		bridge = RemotePreferenceBridge(this)
		settings = SettingsRepository(bridge)
		XposedServiceHelper.registerListener(this)
	}

	override fun onServiceBind(service: XposedService) {
		bridge.bind(service)
	}

	override fun onServiceDied(service: XposedService) {
		bridge.unbind(service)
	}
}
