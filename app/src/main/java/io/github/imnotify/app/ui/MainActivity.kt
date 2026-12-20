package io.github.imnotify.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.imnotify.app.ModuleApplication

class MainActivity : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		enableEdgeToEdge()
		val settings = (application as ModuleApplication).settings
		setContent { ImNotifyApp(settings) }
	}
}
