package io.github.wizard302.wise4chess.feature.analysis

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.wizard302.wise4chess.core.chess.Openings
import io.github.wizard302.wise4chess.core.chess.parseSan
import io.github.wizard302.wise4chess.core.engine.UciEngine
import io.github.wizard302.wise4chess.core.ui.theme.Wise4ChessTheme
import io.github.wizard302.wise4chess.feature.play.ScriptedEngine
import io.github.wizard302.wise4chess.settings.AppSettings
import io.github.wizard302.wise4chess.settings.LocalAppSettings
import java.io.File
import java.time.Duration
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The analysis board with a review; images go to build/outputs/roborazzi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi")
class ReviewScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val names = File("src/main/assets/openings.tsv").reader().use(Openings::read)

    private fun show(vm: AnalysisViewModel) {
        compose.setContent {
            Wise4ChessTheme {
                CompositionLocalProvider(LocalAppSettings provides AppSettings(analysisEngine = false)) {
                    AnalysisScreen(vm, onSettingsChange = {}, onClose = {}, onEditPosition = {}, onPlay = {})
                }
            }
        }
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            vm.state.value.review != null
        }
        compose.waitForIdle()
    }

    @Test
    fun aMissIsExplained() {
        val vm = AnalysisViewModel(openings = { names }, restored = reviewedAnalysis(atPly = 5))
        show(vm)
        compose.onNodeWithText("d3 — Miss").assertExists()
        compose.onNodeWithText("There was a way to win the queen.").assertExists()
        compose.onNodeWithText("Best was Nxg5").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/review.png")

        compose.onNodeWithText("Move counts").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/review_counts.png")
    }

    @Test
    @Config(qualifiers = "ru-w412dp-h915dp-420dpi")
    fun aBlunderInRussianAndThePractice() {
        val vm = AnalysisViewModel(
            launchEngine = { UciEngine(ScriptedEngine()) },
            openings = { names },
            restored = reviewedAnalysis(atPly = 4),
        )
        show(vm)
        compose.onNodeWithText("Qg5 — Зевок").assertExists()
        compose.onNodeWithText("Соперник может забрать ферзя. Теперь позиция проигранная.").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/review_blunder_ru.png")

        compose.onNodeWithText("Повторить ошибки").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Найдите ход лучше, чем d3.").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/review_practice_ru.png")
        vm.onMove(vm.state.value.practice!!.position.parseSan("Nxg5")!!)
        compose.waitForIdle()
        compose.onNodeWithText("Верно: Nxg5.").assertExists()
    }
}
