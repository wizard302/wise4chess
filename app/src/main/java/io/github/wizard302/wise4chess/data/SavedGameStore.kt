package io.github.wizard302.wise4chess.data

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable

/** Everything needed to pick an unfinished game up again. */
@Serializable
data class SavedGame(
    val startFen: String,
    val chess960: Boolean = false,
    /** Moves played, in UCI notation with castling as the king's two-square move. */
    val moves: List<String> = emptyList(),
    /** Time control; 0 minutes means the game has no clock. */
    val minutes: Int = 0,
    val incrementSeconds: Int = 0,
    val whiteMillis: Long = 0,
    val blackMillis: Long = 0,
    val faceToFace: Boolean = false,
    val whiteAtBottom: Boolean = true,
    /** Set for a game against the computer. */
    val botGame: Boolean = false,
    val humanIsWhite: Boolean = true,
    /** The computer's strength; 0 is its full strength. */
    val botElo: Int = 0,
    /** Which engine plays, by the name of its BotEngine entry. */
    val botEngine: String = "STOCKFISH",
)

/**
 * Keeps the game in progress on disk, so closing the app, or Android closing it, loses nothing.
 * There is one slot: the game most recently played.
 */
class SavedGameStore(file: File, scope: CoroutineScope) : JsonFileSlot<SavedGame>(file, SavedGame.serializer(), scope)
