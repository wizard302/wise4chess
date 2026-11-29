package io.github.wizard302.wise4chess.feature.settings

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.wizard302.wise4chess.core.ui.theme.Wise4ChessTheme
import io.github.wizard302.wise4chess.data.downloads.Asset
import io.github.wizard302.wise4chess.data.downloads.DownloadManager
import io.github.wizard302.wise4chess.data.downloads.FetchResponse
import io.github.wizard302.wise4chess.data.downloads.Fetcher
import io.github.wizard302.wise4chess.feature.play.BotGameSetupSheet
import io.github.wizard302.wise4chess.settings.AppSettings
import io.github.wizard302.wise4chess.ui.LocalNetworkAccess
import io.github.wizard302.wise4chess.ui.NetworkAccess
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi")
class DownloadsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val offline = Fetcher { _, _ -> throw IOException("offline") }

    /** 5M installed (a file of the right size is taken as installed), 79M half downloaded. */
    private fun downloads(): DownloadManager {
        RandomAccessFile(File(folder.root, Asset.MAIA_5M.fileName), "rw").use { it.setLength(Asset.MAIA_5M.size) }
        RandomAccessFile(File(folder.root, Asset.MAIA_79M.fileName + ".part"), "rw").use { it.setLength(120_000_000) }
        return DownloadManager(folder.root, CoroutineScope(SupervisorJob() + Dispatchers.Default), offline, { Long.MAX_VALUE })
    }

    private fun show(manager: DownloadManager): () -> AppSettings {
        var latest = AppSettings()
        val viewModel = DownloadsViewModel(manager) { null }
        compose.setContent {
            var settings by remember { mutableStateOf(AppSettings()) }
            latest = settings
            Wise4ChessTheme {
                DownloadsScreen(viewModel, settings, { settings = it }, onClose = {})
            }
        }
        return { latest }
    }

    @Test
    fun listsTheNetworksAndWhereTheyStand() {
        val manager = downloads()
        val settings = show(manager)
        compose.onNodeWithText("Full Stockfish network").assertExists()
        compose.onNodeWithText("Installed · 21 MB · fast").assertExists()
        compose.onNodeWithText("Stopped at 120 MB of 316 MB · most accurate, slower").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/downloads.png")

        // A failed download says why.
        compose.onNodeWithText("Maia-3 23M").assertExists()
        manager.download(Asset.MAIA_23M)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.onAllNodes(androidx.compose.ui.test.hasText("Download failed", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("MAIA_5M", settings().maiaModel)
    }

    @Test
    @Config(qualifiers = "ru-w412dp-h915dp-420dpi")
    fun inRussian() {
        show(downloads())
        compose.onNodeWithText("Полная сеть Stockfish").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/downloads_ru.png")
    }

    @Test
    fun theComputerSheetAsksForMaiaWhenItIsMissing() {
        var opened = 0
        compose.setContent {
            Wise4ChessTheme {
                CompositionLocalProvider(LocalNetworkAccess provides NetworkAccess(maiaInstalled = false, openDownloads = { opened++ })) {
                    BotGameSetupSheet(onDismiss = {}, onStart = {})
                }
            }
        }
        compose.onNodeWithText("Maia").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Maia needs a network, downloaded once in the settings.").assertExists()
        compose.onNodeWithText("Play").assertIsNotEnabled()
        captureScreenRoboImage("build/outputs/roborazzi/bot_sheet_maia_missing.png")
        compose.onNodeWithText("Download Maia").performClick()
        assertEquals(1, opened)
    }
}
