package io.github.wizard302.wise4chess.settings

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** How long the engine looks at each position of a game under review. */
enum class ReviewSpeed(val millisPerPosition: Long) {
    FAST(300),
    NORMAL(1000),
    DEEP(3000),
}

/** The user's preferences. Defaults apply until something has been changed. */
data class AppSettings(
    /** Pieces can be moved by dragging; tapping the piece and then the square always works. */
    val dragPieces: Boolean = true,
    /** A bar beside the board shows the engine's evaluation during a game. */
    val showEvaluation: Boolean = false,
    /** The engine runs on the analysis board. */
    val analysisEngine: Boolean = true,
    /** How many lines the engine shows on the analysis board, 1 to 5. */
    val analysisLines: Int = 3,
    val reviewSpeed: ReviewSpeed = ReviewSpeed.NORMAL,
    /** Stockfish uses its full network once it has been downloaded. */
    val fullStockfish: Boolean = true,
    /** Which Maia-3 network to use, by its [io.github.wizard302.wise4chess.data.downloads.Asset] name. */
    val maiaModel: String = "MAIA_5M",
    /** The analysis board shows the moves Maia expects of a human player. */
    val analysisMaia: Boolean = true,
    /** The rating of that player. */
    val maiaElo: Int = 1500,
)

/** The current settings for any composable that needs them. */
val LocalAppSettings = staticCompositionLocalOf { AppSettings() }

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Reads and stores [AppSettings] on the device. */
class SettingsRepository(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.settingsDataStore)

    val settings: Flow<AppSettings> = dataStore.data
        // An unreadable file falls back to the defaults instead of breaking the app.
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { preferences ->
            AppSettings(
                dragPieces = preferences[DRAG_PIECES] ?: true,
                showEvaluation = preferences[SHOW_EVALUATION] ?: false,
                analysisEngine = preferences[ANALYSIS_ENGINE] ?: true,
                analysisLines = (preferences[ANALYSIS_LINES] ?: 3).coerceIn(1, 5),
                reviewSpeed = ReviewSpeed.entries.firstOrNull { it.name == preferences[REVIEW_SPEED] } ?: ReviewSpeed.NORMAL,
                fullStockfish = preferences[FULL_STOCKFISH] ?: true,
                maiaModel = preferences[MAIA_MODEL] ?: "MAIA_5M",
                analysisMaia = preferences[ANALYSIS_MAIA] ?: true,
                maiaElo = (preferences[MAIA_ELO] ?: 1500).coerceIn(600, 2600),
            )
        }

    suspend fun update(settings: AppSettings) {
        dataStore.edit {
            it[DRAG_PIECES] = settings.dragPieces
            it[SHOW_EVALUATION] = settings.showEvaluation
            it[ANALYSIS_ENGINE] = settings.analysisEngine
            it[ANALYSIS_LINES] = settings.analysisLines
            it[REVIEW_SPEED] = settings.reviewSpeed.name
            it[FULL_STOCKFISH] = settings.fullStockfish
            it[MAIA_MODEL] = settings.maiaModel
            it[ANALYSIS_MAIA] = settings.analysisMaia
            it[MAIA_ELO] = settings.maiaElo
        }
    }

    private companion object {
        val DRAG_PIECES = booleanPreferencesKey("drag_pieces")
        val SHOW_EVALUATION = booleanPreferencesKey("show_evaluation")
        val ANALYSIS_ENGINE = booleanPreferencesKey("analysis_engine")
        val ANALYSIS_LINES = intPreferencesKey("analysis_lines")
        val REVIEW_SPEED = stringPreferencesKey("review_speed")
        val FULL_STOCKFISH = booleanPreferencesKey("full_stockfish")
        val MAIA_MODEL = stringPreferencesKey("maia_model")
        val ANALYSIS_MAIA = booleanPreferencesKey("analysis_maia")
        val MAIA_ELO = intPreferencesKey("maia_elo")
    }
}
