package com.trackr.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// 语义色由 TrackrTheme 和 MaterialTheme 的当前配色派生。

@Immutable
data class BusSemanticColors(
    val busRunningGreen: Color,
    val busArrivingAmber: Color,
    val busPassedGray: Color,
    val routeTrackActive: Color,
    val routeTrackInactive: Color,
    val conditionStopBorder: Color,
    val busChipContainer: Color,
    val busChipContent: Color,
    val stationCardContainer: Color,
    val alertAccent: Color,
)

@Immutable
data class ExtendedColors(
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val legSecondary: Color,
    val walk: Color,
)

internal fun busSemanticColors(colors: TrackrColors, scheme: ColorScheme) = BusSemanticColors(
    busRunningGreen = colors.go,
    busArrivingAmber = colors.go,
    busPassedGray = colors.walk,
    routeTrackActive = scheme.primary,
    routeTrackInactive = scheme.outline,
    conditionStopBorder = colors.warn,
    busChipContainer = colors.goContainer,
    busChipContent = colors.go,
    stationCardContainer = scheme.surface,
    alertAccent = colors.warn,
)

internal fun extendedSemanticColors(colors: TrackrColors, scheme: ColorScheme) = ExtendedColors(
    success = colors.go,
    successContainer = colors.goContainer,
    onSuccessContainer = colors.go,
    warning = colors.warn,
    warningContainer = colors.warnContainer,
    legSecondary = scheme.primary,
    walk = colors.walk,
)

val LightBusSemanticColors = busSemanticColors(LightTrackrColors, LightColorScheme)
val DarkBusSemanticColors = busSemanticColors(DarkTrackrColors, DarkColorScheme)
val LightExtendedColors = extendedSemanticColors(LightTrackrColors, LightColorScheme)
val DarkExtendedColors = extendedSemanticColors(DarkTrackrColors, DarkColorScheme)

val LocalBusSemanticColors = staticCompositionLocalOf { LightBusSemanticColors }

val LocalExtendedColors = staticCompositionLocalOf { LightExtendedColors }

val MaterialTheme.busColors: BusSemanticColors
    @Composable
    @ReadOnlyComposable
    get() = LocalBusSemanticColors.current

val MaterialTheme.extendedColors: ExtendedColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendedColors.current
