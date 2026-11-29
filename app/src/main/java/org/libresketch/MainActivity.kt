// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val studio: Studio = viewModel()
            var settingsOpen by rememberSaveable { mutableStateOf(false) }
            val screenState = rememberSaveableStateHolder()
            var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
            val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                val id = pendingExport
                pendingExport = null
                if (granted && id != null) studio.exportPng(id)
                if (!granted) studio.message = "Storage permission is required to save PNGs on Android 9."
            }
            val exportPicture: (String) -> Unit = { id ->
                if (studio.exportFolder != null || Build.VERSION.SDK_INT >= 29 ||
                    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                    studio.exportPng(id)
                } else if (pendingExport == null) {
                    pendingExport = id
                    storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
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
                val feedback = rememberCoroutineScope()
                val message = studio.message
                LaunchedEffect(message) {
                    if (message != null) {
                        studio.message = null
                        feedback.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(message)
                        }
                    }
                }
                Surface(color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) {
                        val drawing = studio.document
                        BackHandler(settingsOpen || drawing != null) {
                            if (settingsOpen) settingsOpen = false else studio.back()
                        }
                        when {
                            settingsOpen -> SettingsScreen(studio, snackbar) { settingsOpen = false }
                            drawing == null -> screenState.SaveableStateProvider("library") {
                                LibraryScreen(studio, snackbar, exportPicture) { settingsOpen = true }
                            }
                            else -> EditorScreen(studio, drawing, snackbar, exportPicture)
                        }
                    }
                }
            }
        }
    }
}
