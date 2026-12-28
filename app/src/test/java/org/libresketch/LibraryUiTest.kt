// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun filesMenuOnEmptyLibrary() {
        ui.waitUntil(10000) { ui.onAllNodesWithText("No drawings yet").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Files").performClick()
        ui.onNodeWithText("Import project (.lsk)").assertIsEnabled()
        ui.onNodeWithText("Back up library (.zip)").assertIsNotEnabled()
        ui.onNodeWithText("Restore as copies (.zip)").assertIsEnabled()
    }

    @Test fun newDrawingAndBackToProjectMenu() {
        ui.waitUntil(10000) { ui.onAllNodesWithText("No drawings yet").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Create drawing").performClick()
        ui.onNodeWithText("New drawing").performClick()
        ui.onNodeWithText("Create").performClick()
        ui.onNodeWithContentDescription("Review drawing").assertExists()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        val menu = hasContentDescription("More actions for ", substring = true)
        ui.waitUntil(10000) { ui.onAllNodes(menu).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(menu).performClick()
        ui.onNodeWithText("Export project (.lsk)").assertIsEnabled()
        ui.onNodeWithText("Export PNG").assertIsEnabled()
    }
}
