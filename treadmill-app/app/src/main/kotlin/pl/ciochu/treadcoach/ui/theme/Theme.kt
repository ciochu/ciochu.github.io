package pl.ciochu.treadcoach.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// High-contrast palette: readable at arm's length while running.
private val Green = Color(0xFF3DDC84)
private val Amber = Color(0xFFFFB300)
private val Red = Color(0xFFFF5252)

private val DarkColors = darkColorScheme(
    primary = Green,
    onPrimary = Color(0xFF00210F),
    secondary = Amber,
    onSecondary = Color(0xFF2A1800),
    error = Red,
    background = Color(0xFF0E1114),
    onBackground = Color(0xFFE8EAED),
    surface = Color(0xFF161A1E),
    onSurface = Color(0xFFE8EAED),
    surfaceVariant = Color(0xFF22282E),
    onSurfaceVariant = Color(0xFFB0B8C0),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF00873E),
    secondary = Color(0xFFB37A00),
    error = Color(0xFFC62828),
)

/** Status colours shared by maintenance bars, shoe wear and HR zones. */
object StatusColors {
    val ok = Green
    val warning = Amber
    val critical = Red
}

private val Typography = Typography().run {
    copy(
        // Dashboard metric values (speed, time). Tabular digits stop them jittering.
        displayLarge = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 72.sp,
            lineHeight = 76.sp,
        ),
        displayMedium = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 48.sp,
            lineHeight = 52.sp,
        ),
    )
}

/**
 * Dark mode is the default regardless of the system setting; light is opt-in
 * (wired to user preferences in a later stage).
 */
@Composable
fun TreadCoachTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography,
        content = content,
    )
}
