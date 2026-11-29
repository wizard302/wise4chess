package io.github.wizard302.wise4chess.ui

import androidx.compose.runtime.compositionLocalOf

/** Which downloadable networks the device has, and the way to the screen that gets them. */
data class NetworkAccess(
    /** A Maia network is on the device. */
    val maiaInstalled: Boolean = false,
    /** Opens the screen with the downloads. */
    val openDownloads: () -> Unit = {},
)

val LocalNetworkAccess = compositionLocalOf { NetworkAccess() }
