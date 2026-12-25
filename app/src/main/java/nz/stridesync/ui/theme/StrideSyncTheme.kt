package nz.stridesync.ui.theme

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * StrideSync colour tokens (docs/03_ux_and_charts.md §3.7).
 * Dark default (#0E1116) + high-contrast Daylight Light (#F7F9FC), WCAG AA verified.
 */
@Immutable
data class StrideSyncColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val outlineSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val enginePrimary: Color,
    val chassisSecondary: Color,
    val statusReady: Color,
    val statusCaution: Color,
    val statusAlert: Color,
    val bucketHighAer: Color,
    val bucketAnaer: Color,
) {
    /**
     * Returns an accessible tinted pill/banner background that preserves >= 4.5:1 contrast
     * when pairing [accent] or [textPrimary] foreground text on top.
     */
    fun subtleTint(accent: Color): Color = accent.copy(alpha = if (isDark) 0.16f else 0.12f)

    /**
     * Returns high-contrast foreground content colour when [accent] is used as a solid fill.
     */
    fun onSolidAccent(): Color = if (isDark) background else Color.White
}

val DarkStrideSyncColors = StrideSyncColors(
    isDark = true,
    background = Color(0xFF0E1116),
    surface = Color(0xFF161B22),
    surfaceElevated = Color(0xFF1E2530),
    outlineSubtle = Color(0xFF2D3645),
    textPrimary = Color(0xFFF0F4F8),
    textSecondary = Color(0xFFA8B3C2),
    textMuted = Color(0xFF8D99AA),
    enginePrimary = Color(0xFF38BDF8),
    chassisSecondary = Color(0xFFFB923C),
    statusReady = Color(0xFF34D399),
    statusCaution = Color(0xFFFACC15),
    statusAlert = Color(0xFFF87171),
    bucketHighAer = Color(0xFF818CF8),
    bucketAnaer = Color(0xFFE879F9),
)

val LightStrideSyncColors = StrideSyncColors(
    isDark = false,
    background = Color(0xFFF7F9FC),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFEFF3F8),
    outlineSubtle = Color(0xFFCBD5E1),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF64748B),
    enginePrimary = Color(0xFF0369A1),
    chassisSecondary = Color(0xFFC2410C),
    statusReady = Color(0xFF047857),
    statusCaution = Color(0xFFA16207),
    statusAlert = Color(0xFFB91C1C),
    bucketHighAer = Color(0xFF4F46E5),
    bucketAnaer = Color(0xFFA21CAF),
)

private val DarkMaterialScheme = darkColorScheme(
    primary = DarkStrideSyncColors.enginePrimary,
    onPrimary = Color(0xFF0E1116),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = DarkStrideSyncColors.chassisSecondary,
    onSecondary = Color(0xFF0E1116),
    secondaryContainer = Color(0xFF431407),
    onSecondaryContainer = Color(0xFFFFEDD5),
    tertiary = DarkStrideSyncColors.bucketHighAer,
    onTertiary = Color(0xFF0E1116),
    tertiaryContainer = Color(0xFF1E1B4B),
    onTertiaryContainer = Color(0xFFE0E7FF),
    background = DarkStrideSyncColors.background,
    onBackground = DarkStrideSyncColors.textPrimary,
    surface = DarkStrideSyncColors.surface,
    onSurface = DarkStrideSyncColors.textPrimary,
    surfaceVariant = DarkStrideSyncColors.surfaceElevated,
    onSurfaceVariant = DarkStrideSyncColors.textSecondary,
    surfaceContainerLowest = DarkStrideSyncColors.background,
    surfaceContainerLow = DarkStrideSyncColors.surface,
    surfaceContainer = DarkStrideSyncColors.surface,
    surfaceContainerHigh = DarkStrideSyncColors.surfaceElevated,
    surfaceContainerHighest = Color(0xFF252D3B),
    outline = DarkStrideSyncColors.outlineSubtle,
    outlineVariant = DarkStrideSyncColors.outlineSubtle,
    error = DarkStrideSyncColors.statusAlert,
    onError = Color(0xFF0E1116),
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFEE2E2),
)

private val LightMaterialScheme = lightColorScheme(
    primary = LightStrideSyncColors.enginePrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = LightStrideSyncColors.chassisSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEDD5),
    onSecondaryContainer = Color(0xFF7C2D12),
    tertiary = LightStrideSyncColors.bucketHighAer,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0E7FF),
    onTertiaryContainer = Color(0xFF312E81),
    background = LightStrideSyncColors.background,
    onBackground = LightStrideSyncColors.textPrimary,
    surface = LightStrideSyncColors.surface,
    onSurface = LightStrideSyncColors.textPrimary,
    surfaceVariant = LightStrideSyncColors.surfaceElevated,
    onSurfaceVariant = LightStrideSyncColors.textSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = LightStrideSyncColors.background,
    surfaceContainer = LightStrideSyncColors.surface,
    surfaceContainerHigh = LightStrideSyncColors.surfaceElevated,
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = LightStrideSyncColors.outlineSubtle,
    outlineVariant = LightStrideSyncColors.outlineSubtle,
    error = LightStrideSyncColors.statusAlert,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

/**
 * Spacing, border, and touch-target tokens (4 dp grid).
 */
object StrideSyncDimens {
    val grid = 4.dp
    val spaceXs = 4.dp
    val spaceSm = 8.dp
    val spaceMd = 12.dp
    val spaceLg = 16.dp
    val spaceXl = 24.dp

    val cardRadius = 16.dp
    val chipRadius = 8.dp
    val buttonRadius = 12.dp
    val hairlineBorder = 1.dp

    val minTouchTarget = 48.dp
    val flashcardMinHeight = 148.dp
    val screenHorizontalPadding = 16.dp
    val sectionSpacing = 12.dp
}

val StrideSyncShapes = Shapes(
    extraSmall = RoundedCornerShape(StrideSyncDimens.chipRadius),
    small = RoundedCornerShape(StrideSyncDimens.chipRadius),
    medium = RoundedCornerShape(StrideSyncDimens.buttonRadius),
    large = RoundedCornerShape(StrideSyncDimens.cardRadius),
    extraLarge = RoundedCornerShape(20.dp),
)

val DisplayMetricTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Bold,
    fontSize = 32.sp,
    lineHeight = 36.sp,
    fontFeatureSettings = "tnum",
)

val StrideSyncTypography = Typography(
    displayLarge = DisplayMetricTextStyle,
    displayMedium = DisplayMetricTextStyle.copy(fontSize = 28.sp, lineHeight = 32.sp),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontFeatureSettings = "tnum",
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontFeatureSettings = "tnum",
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = "tnum",
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
        fontFeatureSettings = "tnum",
    ),
)

fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = "tnum")

val LocalStrideSyncColors = staticCompositionLocalOf { DarkStrideSyncColors }
val LocalReduceMotionOverride = staticCompositionLocalOf<Boolean?> { null }

object StrideSyncTheme {
    val colors: StrideSyncColors
        @Composable
        get() = LocalStrideSyncColors.current
}

/**
 * Checks Android system animator status and ANIMATOR_DURATION_SCALE so flashcards and transitions
 * cross-fade cleanly instead of flipping in 3D when Reduce Motion / Remove Animations is enabled.
 */
@Composable
fun rememberReduceMotionEnabled(): Boolean {
    val override = LocalReduceMotionOverride.current
    if (override != null) return override

    val context = LocalContext.current
    var reduceMotion by remember(context) { mutableStateOf(isReduceMotionActive(context)) }

    if (!LocalView.current.isInEditMode) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            reduceMotion = isReduceMotionActive(context)
        }
    }
    return reduceMotion
}

fun isReduceMotionActive(context: Context): Boolean {
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    val scale = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f,
        )
    }.getOrDefault(1.0f)
    return !animatorsEnabled || scale == 0f
}

@Composable
fun StrideSyncTheme(
    darkTheme: Boolean = true,
    reduceMotionOverride: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val strideColors = if (darkTheme) DarkStrideSyncColors else LightStrideSyncColors
    val materialScheme = if (darkTheme) DarkMaterialScheme else LightMaterialScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity()
            if (activity != null) {
                val controller = WindowCompat.getInsetsController(activity.window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalStrideSyncColors provides strideColors,
        LocalReduceMotionOverride provides reduceMotionOverride,
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = StrideSyncTypography,
            shapes = StrideSyncShapes,
            content = content,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
