package com.nexo.mailai.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexo.mailai.core.model.ThemeMode

// Palette carefully sampled from the 3 dark-mode Gmail reference screenshots.
object MailAiPalette {
  val DarkCanvas = Color(0xFF121318)
  val DarkSurface = Color(0xFF191B22)
  val DarkDrawer = Color(0xFF1E2027)
  val DarkPillSearch = Color(0xFF20232E)
  val DarkBottomBar = Color(0xFF1E2029)
  val DarkCard = Color(0xFF1D202A)
  val DarkCardElevated = Color(0xFF252936)
  val DarkDivider = Color(0xFF2E313D)

  // Slate-indigo active pill & Extended FAB ("Soạn thư")
  val SlateIndigo = Color(0xFF414865)
  val SlateIndigoSoft = Color(0xFF353B54)
  val SlateIndigoOn = Color(0xFFEAEDFF)

  // Mint green unread / promotions badge ("4 mới", "4 mục mới")
  val MintBadge = Color(0xFF81C995)
  val MintBadgeText = Color(0xFF0B2415)

  // Text colors
  val DarkOnSurface = Color(0xFFE5E7EE)
  val DarkOnSurfaceVariant = Color(0xFFA2A8B8)
  val DarkSectionLabel = Color(0xFFB8BDC9)

  // Status colors
  val WarningAmber = Color(0xFFF4B400)
  val ErrorCoral = Color(0xFFFF8B80)
  val SuccessMint = Color(0xFF81C995)

  // Pastel circular avatars matching screenshot 1
  val AvatarPastels = listOf(
    Color(0xFF8A96E3), // Lavender
    Color(0xFFF4B400), // Amber
    Color(0xFF4CC4DB), // Cyan
    Color(0xFFA8B4DC), // Periwinkle
    Color(0xFFFF8B6A), // Salmon
    Color(0xFFC7A6EB), // Soft Lilac
    Color(0xFF81C995), // Mint
    Color(0xFFF28B82), // Rose
  )

  val AvatarTextDark = Color(0xFF14161D)

  // Light mode companion palette
  val LightCanvas = Color(0xFFF5F6FA)
  val LightSurface = Color(0xFFFFFFFF)
  val LightPill = Color(0xFFE8ECF5)
  val LightAccent = Color(0xFF3B4B80)
  val LightAccentContainer = Color(0xFFDCE2FA)
  val LightOnSurface = Color(0xFF1A1C24)
  val LightOnSurfaceVariant = Color(0xFF5A6072)
  val LightDivider = Color(0xFFDDE1EC)
}

private val MailAiDarkColors = darkColorScheme(
  primary = Color(0xFFB4C2FF),
  onPrimary = Color(0xFF17224B),
  primaryContainer = MailAiPalette.SlateIndigo,
  onPrimaryContainer = MailAiPalette.SlateIndigoOn,
  secondary = MailAiPalette.MintBadge,
  onSecondary = MailAiPalette.MintBadgeText,
  secondaryContainer = MailAiPalette.SlateIndigoSoft,
  onSecondaryContainer = MailAiPalette.SlateIndigoOn,
  tertiary = Color(0xFF4CC4DB),
  onTertiary = Color(0xFF0A252C),
  background = MailAiPalette.DarkCanvas,
  onBackground = MailAiPalette.DarkOnSurface,
  surface = MailAiPalette.DarkCanvas,
  onSurface = MailAiPalette.DarkOnSurface,
  surfaceVariant = MailAiPalette.DarkPillSearch,
  onSurfaceVariant = MailAiPalette.DarkOnSurfaceVariant,
  surfaceContainerLowest = Color(0xFF0E0F14),
  surfaceContainerLow = MailAiPalette.DarkSurface,
  surfaceContainer = MailAiPalette.DarkCard,
  surfaceContainerHigh = MailAiPalette.DarkDrawer,
  surfaceContainerHighest = MailAiPalette.DarkCardElevated,
  outline = Color(0xFF424759),
  outlineVariant = MailAiPalette.DarkDivider,
  error = MailAiPalette.ErrorCoral,
  onError = Color(0xFF3D0C08),
  errorContainer = Color(0xFF5A1D19),
  onErrorContainer = Color(0xFFFFDAD6),
)

private val MailAiLightColors = lightColorScheme(
  primary = MailAiPalette.LightAccent,
  onPrimary = Color.White,
  primaryContainer = MailAiPalette.LightAccentContainer,
  onPrimaryContainer = Color(0xFF162147),
  secondary = Color(0xFF1E7E45),
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFD2F2DC),
  onSecondaryContainer = Color(0xFF072B15),
  background = MailAiPalette.LightCanvas,
  onBackground = MailAiPalette.LightOnSurface,
  surface = MailAiPalette.LightSurface,
  onSurface = MailAiPalette.LightOnSurface,
  surfaceVariant = MailAiPalette.LightPill,
  onSurfaceVariant = MailAiPalette.LightOnSurfaceVariant,
  surfaceContainerLowest = Color.White,
  surfaceContainerLow = Color(0xFFF9FAFD),
  surfaceContainer = Color(0xFFF1F3F9),
  surfaceContainerHigh = Color(0xFFECEFF6),
  surfaceContainerHighest = Color(0xFFE4E8F2),
  outline = Color(0xFF757B8E),
  outlineVariant = MailAiPalette.LightDivider,
)

val DisplayFontFamily = FontFamily(Font(R.font.plus_jakarta_sans, FontWeight.Normal))
val BodyFontFamily = FontFamily(Font(R.font.inter, FontWeight.Normal))
val MonoFontFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))

val MailAiTypography = Typography(
  headlineSmall = TextStyle(
    fontFamily = DisplayFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 22.sp,
    lineHeight = 28.sp,
    letterSpacing = (-0.2).sp,
  ),
  titleLarge = TextStyle(
    fontFamily = DisplayFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 20.sp,
    lineHeight = 26.sp,
  ),
  titleMedium = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 22.sp,
  ),
  titleSmall = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  ),
  bodyLarge = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 15.sp,
    lineHeight = 22.sp,
  ),
  bodyMedium = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  ),
  bodySmall = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 16.sp,
  ),
  labelLarge = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  ),
  labelMedium = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 12.sp,
    lineHeight = 16.sp,
  ),
  labelSmall = TextStyle(
    fontFamily = BodyFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 14.sp,
  ),
)

val MailAiShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(24.dp),
  extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun MailAiTheme(
  themeMode: ThemeMode = ThemeMode.DARK,
  content: @Composable () -> Unit,
) {
  val useDark = when (themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
  }
  MaterialTheme(
    colorScheme = if (useDark) MailAiDarkColors else MailAiLightColors,
    typography = MailAiTypography,
    shapes = MailAiShapes,
    content = content,
  )
}
