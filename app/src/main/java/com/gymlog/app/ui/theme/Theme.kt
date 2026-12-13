package com.gymlog.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.gymlog.app.ui.common.LocalWeightDisplay
import com.gymlog.app.ui.common.WeightDisplay
import com.gymlog.app.ui.common.savedWeightUnit
import com.gymlog.app.ui.common.weightDisplayPreferences

private val GymLogColorScheme = darkColorScheme(
    primary = Color(0xFFFF616B),
    onPrimary = Color(0xFF260004),
    primaryContainer = Color(0xFF64202A),
    onPrimaryContainer = Color(0xFFFFDADF),
    secondary = Color(0xFFE7A6AD),
    onSecondary = Color(0xFF35171C),
    secondaryContainer = Color(0xFF43252A),
    onSecondaryContainer = Color(0xFFF8CFD4),
    background = Color(0xFF0D0D0F),
    onBackground = Color(0xFFF5F3F4),
    surface = Color(0xFF141416),
    onSurface = Color(0xFFF5F3F4),
    surfaceVariant = Color(0xFF232326),
    onSurfaceVariant = Color(0xFFBBB7BB),
    surfaceContainer = Color(0xFF1B1B1E),
    surfaceContainerHigh = Color(0xFF232326),
    outline = Color(0xFF888387),
    outlineVariant = Color(0xFF383539)
)

@Composable
fun GymLogTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.weightDisplayPreferences() }
    var unit by remember(preferences) { mutableStateOf(context.savedWeightUnit()) }
    CompositionLocalProvider(
        LocalWeightDisplay provides WeightDisplay(unit) {
            unit = it
            preferences.edit().putString("weight_unit", it.name).apply()
        }
    ) {
        MaterialTheme(
            colorScheme = GymLogColorScheme,
            shapes = Shapes(medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp)),
            content = content
        )
    }
}
