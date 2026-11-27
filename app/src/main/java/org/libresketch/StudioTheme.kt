// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val EverforestLight = lightColorScheme(
    primary = Color(0xFF405B35), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDE7C8), onPrimaryContainer = Color(0xFF283923),
    secondary = Color(0xFF5E652F), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE7E5CA), onSecondaryContainer = Color(0xFF373B23),
    tertiary = Color(0xFF78533F), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF4DDC7), onTertiaryContainer = Color(0xFF4A3024),
    background = Color(0xFFFDF6E3), onBackground = Color(0xFF333E43),
    surface = Color(0xFFFDF6E3), onSurface = Color(0xFF333E43),
    surfaceVariant = Color(0xFFEFEAD4), onSurfaceVariant = Color(0xFF485356),
    surfaceContainerLowest = Color(0xFFFFFBEE), surfaceContainerLow = Color(0xFFF8F1DC),
    surfaceContainer = Color(0xFFF1EDDC), surfaceContainerHigh = Color(0xFFEBE6D3),
    surfaceContainerHighest = Color(0xFFE4DECA),
    outline = Color(0xFF737C72), outlineVariant = Color(0xFFBFC3B0),
    error = Color(0xFFA93039), onError = Color.White,
)

private val TokyoNight = darkColorScheme(
    primary = Color(0xFF7AA2F7), onPrimary = Color(0xFF182443),
    primaryContainer = Color(0xFF2C3D62), onPrimaryContainer = Color(0xFFDEE7FF),
    secondary = Color(0xFF9ECE6A), onSecondary = Color(0xFF23351B),
    secondaryContainer = Color(0xFF32472A), onSecondaryContainer = Color(0xFFD8EDC2),
    tertiary = Color(0xFFBB9AF7), onTertiary = Color(0xFF382550),
    tertiaryContainer = Color(0xFF463562), onTertiaryContainer = Color(0xFFF0DFFF),
    background = Color(0xFF1A1B26), onBackground = Color(0xFFC0CAF5),
    surface = Color(0xFF1A1B26), onSurface = Color(0xFFC0CAF5),
    surfaceVariant = Color(0xFF292E42), onSurfaceVariant = Color(0xFFB3BBD5),
    surfaceContainerLowest = Color(0xFF16161E), surfaceContainerLow = Color(0xFF20212E),
    surfaceContainer = Color(0xFF24283B), surfaceContainerHigh = Color(0xFF292E42),
    surfaceContainerHighest = Color(0xFF32384F),
    outline = Color(0xFF858CAB), outlineVariant = Color(0xFF484F6A),
    error = Color(0xFFF7768E), onError = Color(0xFF481A29),
)

@Composable
internal fun StudioTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        Appearance.System -> isSystemInDarkTheme()
        Appearance.Light -> false
        Appearance.Dark -> true
    }
    MaterialTheme(colorScheme = if (dark) TokyoNight else EverforestLight, content = content)
}
