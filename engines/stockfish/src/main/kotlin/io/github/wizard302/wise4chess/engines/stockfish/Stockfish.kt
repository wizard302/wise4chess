package io.github.wizard302.wise4chess.engines.stockfish

import android.content.Context
import io.github.wizard302.wise4chess.core.engine.ProcessTransport
import io.github.wizard302.wise4chess.core.engine.UciEngine
import java.io.File

/** The Stockfish builds that ship inside the app. */
object Stockfish {
    /** Display name of the bundled engine. */
    const val LITE_NAME = "Stockfish 19 Lite"

    /** Display name of the engine with its full network. */
    const val FULL_NAME = "Stockfish 19"

    /** The network the full engine is built for (Stockfish 19's default, CC0). */
    const val NETWORK_NAME = "nn-1a298aa575a0.nnue"

    /**
     * Starts Stockfish with the small built-in network as a separate process. The caller runs
     * [UciEngine.start] and eventually [UciEngine.close].
     */
    fun launchLite(context: Context): UciEngine = UciEngine(ProcessTransport(listOf(binary(context, "libstockfish_lite.so")), context.filesDir))

    /**
     * Starts Stockfish with its full [network], downloaded separately. The network is set
     * before anything else, so the engine loads it while the handshake runs; if the file is
     * unusable the engine quits at its first search.
     */
    fun launchFull(context: Context, network: File): UciEngine {
        val transport = ProcessTransport(listOf(binary(context, "libstockfish.so")), context.filesDir)
        transport.writeLine("setoption name EvalFile value ${network.absolutePath}")
        return UciEngine(transport)
    }

    private fun binary(context: Context, name: String): String {
        val executable = File(context.applicationInfo.nativeLibraryDir, name)
        check(executable.exists()) { "Engine binary is missing: $executable" }
        return executable.absolutePath
    }
}
