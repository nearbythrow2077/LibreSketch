// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(studio: Studio, snackbar: SnackbarHostState, back: () -> Unit) {
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { selected ->
        if (selected != null) studio.changeExportFolder(selected)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = back) { Icon(painterResource(R.drawable.ic_back), "Back to library") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SettingsGroup("Appearance") {
                    Column(Modifier.selectableGroup()) {
                        Appearance.entries.forEach { appearance ->
                            val name = when (appearance) {
                                Appearance.System -> "Follow system"
                                Appearance.Light -> "Everforest Light"
                                Appearance.Dark -> "Tokyo Night"
                            }
                            val selected = studio.appearance == appearance
                            Row(
                                Modifier.fillMaxWidth().selectable(
                                    selected = selected, onClick = { studio.theme(appearance) }, role = Role.RadioButton,
                                ).heightIn(min = 48.dp).padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected, onClick = null)
                                Text(name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
                SettingsGroup("Storage") {
                    ListItem(
                        headlineContent = { Text("Default save location") },
                        supportingContent = { Text(studio.exportFolderName ?: "Pictures") },
                    )
                    Row(Modifier.padding(start = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { folderPicker.launch(studio.exportFolder) },
                            enabled = !studio.changingExportFolder,
                        ) { Text("Choose folder") }
                        if (studio.exportFolder != null) {
                            TextButton(
                                onClick = { studio.changeExportFolder(null) },
                                enabled = !studio.changingExportFolder,
                            ) { Text("Use Pictures") }
                        }
                    }
                }
                SettingsGroup("Canvas controls") {
                    ListItem(
                        headlineContent = { Text("History taps") },
                        supportingContent = { Text("Two-finger tap to undo, three-finger tap to redo.") },
                        trailingContent = {
                            Switch(
                                checked = studio.historyTaps,
                                onCheckedChange = studio::setHistoryTapPreference,
                                modifier = Modifier.semantics { contentDescription = "History taps" },
                            )
                        },
                    )
                }
                SettingsGroup("About LibreSketch") {
                    ListItem(headlineContent = { Text("Developer") }, supportingContent = { Text("nearbythrow2077") })
                    ListItem(
                        headlineContent = { Text("License") },
                        supportingContent = { Text("GNU Affero General Public License v3.0 or later (AGPL-3.0-or-later)") },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleMedium)
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), content = content)
        }
    }
}
