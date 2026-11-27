// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val studio: Studio = viewModel()
            val wideCanvas = studio.document?.let { it.width > it.height } == true
            LaunchedEffect(wideCanvas) {
                requestedOrientation = if (wideCanvas) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            val dark = when (studio.appearance) {
                Appearance.System -> isSystemInDarkTheme()
                Appearance.Light -> false
                Appearance.Dark -> true
            }
            SideEffect {
                val clear = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            StudioTheme(studio.appearance) {
                val snackbar = remember { SnackbarHostState() }
                val message = studio.message
                LaunchedEffect(message) {
                    if (message != null) {
                        snackbar.showSnackbar(message)
                        studio.message = null
                    }
                }
                Surface(color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) {
                        val drawing = studio.document
                        BackHandler(drawing != null) { studio.back() }
                        if (drawing == null) LibraryScreen(studio, snackbar)
                        else EditorScreen(studio, drawing, snackbar)
                    }
                }
            }
        }
    }
}
