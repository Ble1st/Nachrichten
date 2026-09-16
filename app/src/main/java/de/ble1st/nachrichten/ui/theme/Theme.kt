package de.ble1st.nachrichten.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val Blue80 = Color(0xFFA8CBE8)
private val Blue40 = Color(0xFF0B4A7A)
private val Green80 = Color(0xFFA8E8C0)
private val Ink90 = Color(0xFFF1F4F6)
private val Ink10 = Color(0xFF15191D)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E5F91),
    onPrimary = Color.White,
    primaryContainer = Blue80,
    onPrimaryContainer = Color(0xFF001D33),
    secondary = Color(0xFF2E7D5B),
    secondaryContainer = Green80,
    background = Ink90,
    surface = Ink90,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9FCBF0),
    onPrimary = Blue40,
    primaryContainer = Color(0xFF0B4A7A),
    onPrimaryContainer = Blue80,
    secondary = Color(0xFF8FD4AE),
    background = Ink10,
    surface = Ink10,
)

/** MaterialExpressiveTheme ist in material3 1.4.0 intern (gleiche Begründung wie in
 * Galerie/Dateimanager), daher wird der Expressive-Look über großzügigere Ecken-Radien auf
 * Basis der öffentlichen MaterialTheme-Composable nachgebildet. */
private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun NachrichtenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = ExpressiveShapes,
        content = content,
    )
}
