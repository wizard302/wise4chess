package io.github.wizard302.wise4chess.data.downloads

/** What identifies a downloadable file: its name, exact size and SHA-256, and where to get it. */
data class FileSpec(val fileName: String, val size: Long, val sha256: String, val urls: List<String>)

/**
 * A file the app can download on request: networks too large for the APK. Each is pinned to
 * an exact version by its size and SHA-256, and fetched from where its authors publish it.
 *
 * @param urls tried in order until one delivers the file.
 */
enum class Asset(
    val fileName: String,
    val size: Long,
    val sha256: String,
    val urls: List<String>,
) {
    /** Stockfish 19's default network (CC0), for the full-strength engine. */
    STOCKFISH_NETWORK(
        fileName = "nn-1a298aa575a0.nnue",
        size = 98_511_183,
        sha256 = "1a298aa575a085434d29027978dc36867fe9c5bcea9376654b7a8eba1e52dfc2",
        urls = listOf(
            "https://tests.stockfishchess.org/api/nn/nn-1a298aa575a0.nnue",
            "https://data.stockfishchess.org/nn/nn-1a298aa575a0.nnue",
            "https://github.com/official-stockfish/networks/raw/master/nn-1a298aa575a0.nnue",
        ),
    ),

    /** Maia-3 5M (CSSLab, AGPL-3.0), from Hugging Face at a fixed revision. */
    MAIA_5M(
        fileName = "maia3-5m.pt",
        size = 20_968_049,
        sha256 = "ba14208b2992d85502f5fb501934abf6aaaeb355e9f3fdf90e326911f562524f",
        urls = listOf(huggingFace("UofTCSSLab/Maia3-5M", "b6559de2398d7140b985f28fd2c19fb5e47ddabe", "maia3-5m.pt")),
    ),

    MAIA_23M(
        fileName = "maia3-23m.pt",
        size = 91_799_307,
        sha256 = "bce6cd1af5f0399ac7eed33fabb7a6a2ef6193662c2740f262bf93af7bfb3569",
        urls = listOf(huggingFace("UofTCSSLab/Maia3-23M", "51a0145a8178046f7de23119160b136672deeb2b", "maia3-23m.pt")),
    ),

    MAIA_79M(
        fileName = "maia3-79m.pt",
        size = 315_651_851,
        sha256 = "3fc6181d5db789b45a15305732148757ae74efa3e0028e81ba335b462dac45c2",
        urls = listOf(huggingFace("UofTCSSLab/Maia3-79M", "a107d6ceb7b298cb04ae1da4edffe2939858b894", "maia3-79m.pt")),
    ),
    ;

    val spec: FileSpec get() = FileSpec(fileName, size, sha256, urls)

    companion object {
        /** The Maia networks, smallest first. */
        val MAIA = listOf(MAIA_5M, MAIA_23M, MAIA_79M)
    }
}

private fun huggingFace(repo: String, revision: String, file: String) = "https://huggingface.co/$repo/resolve/$revision/$file"
