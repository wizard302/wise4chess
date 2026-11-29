package io.github.wizard302.wise4chess.engines.maia

import java.io.Closeable
import java.io.File
import java.io.IOException

/** The sizes of a Maia-3 network, read from the shapes of its weights. */
data class MaiaConfig(
    val dim: Int,
    val heads: Int,
    val headHidden: Int,
    val eloDim: Int,
    val gabGen: Int,
    val gabSquare: Int,
    val gabHidden: Int,
    val blocks: Int,
    val history: Int,
) {
    internal fun toIntArray() = intArrayOf(dim, heads, headHidden, eloDim, gabGen, gabSquare, gabHidden, blocks, history)

    companion object {
        fun of(tensors: Map<String, TensorInfo>): MaiaConfig {
            fun shape(name: String): List<Int> =
                (tensors[name] ?: tensors[name.replace("gab", "smolgen")])?.shape ?: throw IOException("Not a Maia-3 network: $name missing")
            val token = shape("token_projection.weight")
            val eloDim = shape("elo_embedding_low.weight").last()
            val gabGen = shape("gab_shared_weight").last()
            val layer = "transformer.layers.0.self_attn."
            val gabSquare = tensors["${layer}sm1.weight"]?.shape?.first() ?: 0
            val generator = shape("${layer}sm3.weight").first()
            val blocks = tensors.keys.mapNotNull { Regex("""transformer\.layers\.(\d+)\.""").find(it)?.groupValues?.get(1)?.toInt() }
                .maxOrNull()?.plus(1) ?: 0
            val board = token[1] - 2 * eloDim
            if (board <= 0 || board % 12 != 0 || generator % gabGen != 0) throw IOException("Not a Maia-3 network: unexpected shapes")
            return MaiaConfig(
                dim = token[0],
                heads = generator / gabGen,
                headHidden = shape("proj_sq_from.weight").first(),
                eloDim = eloDim,
                gabGen = gabGen,
                gabSquare = gabSquare,
                gabHidden = shape("${layer}sm2.weight").first(),
                blocks = blocks,
                history = board / 12,
            )
        }
    }
}

/** The network's answer for one position, from the side to move's point of view. */
class MaiaOutput(
    /** Logits of the 4352 moves in Maia's indexing; see [MaiaMoves]. */
    val policy: FloatArray,
    /** Logits of loss, draw and win. */
    val value: FloatArray,
)

/**
 * A Maia-3 network loaded from a PyTorch checkpoint. The weights stay in the file, mapped
 * into memory; [close] releases them. Calls are serialised.
 */
class MaiaNetwork(file: File, threads: Int = 1) : Closeable {
    val config: MaiaConfig
    private var handle: Long

    init {
        val tensors = TorchCheckpoint.read(file)
        config = MaiaConfig.of(tensors)
        MaiaNative.load()
        val names = tensors.keys.toTypedArray()
        handle = MaiaNative.create(
            file.absolutePath,
            config.toIntArray(),
            names,
            LongArray(names.size) { tensors.getValue(names[it]).offset },
            LongArray(names.size) { tensors.getValue(names[it]).count },
        )
        MaiaNative.setThreads(handle, threads)
    }

    /** Values per square the network reads: [MaiaConfig.history] positions of 12 planes. */
    val featuresPerSquare: Int get() = 12 * config.history

    @Synchronized
    fun evaluate(features: FloatArray, selfElo: Int, oppoElo: Int): MaiaOutput {
        check(handle != 0L) { "The network has been closed" }
        require(features.size == 64 * featuresPerSquare) { "Expected ${64 * featuresPerSquare} features" }
        val policy = FloatArray(MaiaMoves.SIZE)
        val value = FloatArray(3)
        MaiaNative.evaluate(handle, features, selfElo.toFloat(), oppoElo.toFloat(), policy, value)
        return MaiaOutput(policy, value)
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) MaiaNative.destroy(handle)
        handle = 0L
    }
}

/** The C++ side. On the JVM in tests the library comes from the path in a system property. */
internal object MaiaNative {
    private const val LIBRARY_PROPERTY = "wise4chess.maia.library"

    @Volatile
    private var loaded = false

    @Synchronized
    fun load() {
        if (loaded) return
        val path = System.getProperty(LIBRARY_PROPERTY)
        if (path != null) System.load(path) else System.loadLibrary("maia")
        loaded = true
    }

    @JvmStatic
    external fun create(path: String, config: IntArray, names: Array<String>, offsets: LongArray, counts: LongArray): Long

    @JvmStatic
    external fun setThreads(handle: Long, threads: Int)

    @JvmStatic
    external fun evaluate(handle: Long, features: FloatArray, selfElo: Float, oppoElo: Float, policy: FloatArray, value: FloatArray)

    @JvmStatic
    external fun destroy(handle: Long)
}
