package io.github.wizard302.wise4chess.data.downloads

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a downloadable file stands. */
sealed interface AssetState {
    /** Not on the device; [partial] bytes of an interrupted download are kept for resuming. */
    data class Missing(val partial: Long = 0) : AssetState

    data class Downloading(val done: Long, val total: Long) : AssetState

    /** Downloaded, its checksum being computed. */
    data object Verifying : AssetState

    data class Installed(val file: File) : AssetState

    data class Failed(val problem: DownloadProblem, val partial: Long = 0) : AssetState
}

enum class DownloadProblem {
    /** No connection, or every source failed. */
    NETWORK,

    /** The file arrived but is not the expected one. */
    CORRUPT,

    /** Not enough free space. */
    NO_SPACE,
}

/** The start of an HTTP response body. [offset] is where it starts in the file: 0 if the server ignored the range. */
class FetchResponse(val offset: Long, val stream: InputStream) : Closeable {
    override fun close() = stream.close()
}

/** Opens a URL from byte [from] on. */
fun interface Fetcher {
    @Throws(IOException::class)
    fun open(url: String, from: Long): FetchResponse
}

/** Plain HTTPS with resuming by range requests. Sends nothing but a generic user agent. */
object HttpFetcher : Fetcher {
    override fun open(url: String, from: Long): FetchResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Wise4Chess")
        if (from > 0) connection.setRequestProperty("Range", "bytes=$from-")
        val code = connection.responseCode
        val offset = when (code) {
            HttpURLConnection.HTTP_OK -> 0L
            HttpURLConnection.HTTP_PARTIAL -> {
                val range = connection.getHeaderField("Content-Range") ?: ""
                Regex("""bytes (\d+)-""").find(range)?.groupValues?.get(1)?.toLongOrNull() ?: throw IOException("Bad range")
            }
            else -> {
                connection.disconnect()
                throw IOException("HTTP $code")
            }
        }
        return FetchResponse(offset, connection.inputStream)
    }
}

/**
 * Downloads [Asset]s into [directory], one file each, resuming where a download stopped and
 * keeping a file only once its SHA-256 matches. Downloads run in [scope], so they go on
 * while the app is open, whatever the screen.
 */
class DownloadManager(
    private val directory: File,
    private val scope: CoroutineScope,
    private val fetcher: Fetcher,
    /** Bytes that can still be written to a directory. */
    private val freeSpace: (File) -> Long,
    private val spec: (Asset) -> FileSpec = Asset::spec,
) {
    private val jobs = HashMap<Asset, Job>()
    private val mutableStates = MutableStateFlow(Asset.entries.associateWith { initialState(it) })

    val states: StateFlow<Map<Asset, AssetState>> = mutableStates.asStateFlow()

    /** The file of [asset] if it is installed. */
    fun file(asset: Asset): File? = (states.value[asset] as? AssetState.Installed)?.file

    @Synchronized
    fun download(asset: Asset) {
        if (jobs[asset]?.isActive == true || file(asset) != null) return
        jobs[asset] = scope.launch { fetch(asset, coroutineContext[Job]!!) }
    }

    /** Stops a download; what has arrived is kept for later. */
    @Synchronized
    fun cancel(asset: Asset) {
        jobs.remove(asset)?.cancel()
        set(asset, AssetState.Missing(partFile(asset).length()))
    }

    @Synchronized
    fun delete(asset: Asset) {
        jobs.remove(asset)?.cancel()
        target(asset).delete()
        partFile(asset).delete()
        set(asset, AssetState.Missing())
    }

    /**
     * Installs a file the user downloaded by hand, recognised by its checksum. Returns the
     * asset it turned out to be, or null if it is none of them.
     */
    suspend fun import(open: () -> InputStream?): Asset? = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val temporary = File(directory, "import.part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val stream = open() ?: throw IOException("Cannot open the file")
            var size = 0L
            stream.use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        size += read
                        // Nothing to import is this large; stop before filling the disk.
                        if (size > Asset.entries.maxOf { spec(it).size }) return@withContext null
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            val hash = digest.digest().toHex()
            val asset = Asset.entries.firstOrNull { spec(it).size == size && spec(it).sha256 == hash } ?: return@withContext null
            synchronized(this@DownloadManager) {
                jobs.remove(asset)?.cancel()
                partFile(asset).delete()
                if (!temporary.renameTo(target(asset))) throw IOException("Cannot install ${spec(asset).fileName}")
                set(asset, AssetState.Installed(target(asset)))
            }
            asset
        } finally {
            temporary.delete()
        }
    }

    private suspend fun fetch(asset: Asset, job: Job) = withContext(Dispatchers.IO) {
        // A cancelled download may still be finishing a write; its news no longer counts.
        val set = { state: AssetState -> report(asset, job, state) }
        directory.mkdirs()
        val part = partFile(asset)
        if (part.length() > spec(asset).size) part.delete()
        if (freeSpace(directory) < spec(asset).size - part.length() + SPACE_MARGIN) {
            set(AssetState.Failed(DownloadProblem.NO_SPACE, part.length()))
            return@withContext
        }
        var problem = DownloadProblem.NETWORK
        for (url in spec(asset).urls) {
            try {
                if (part.length() < spec(asset).size) receive(asset, url, part, set)
                set(AssetState.Verifying)
                if (part.length() != spec(asset).size || sha256(part) != spec(asset).sha256) {
                    // Resuming onto a different file, or a mirror serving something else:
                    // start over from the next source.
                    part.delete()
                    problem = DownloadProblem.CORRUPT
                    continue
                }
                if (!part.renameTo(target(asset))) throw IOException("Cannot install ${spec(asset).fileName}")
                set(AssetState.Installed(target(asset)))
                return@withContext
            } catch (_: IOException) {
                problem = DownloadProblem.NETWORK
            }
        }
        set(AssetState.Failed(problem, part.length()))
    }

    private suspend fun receive(asset: Asset, url: String, part: File, set: (AssetState) -> Unit) = withContext(Dispatchers.IO) {
        val have = part.length()
        fetcher.open(url, have).use { response ->
            if (response.offset != 0L && response.offset != have) throw IOException("Unexpected range")
            var done = response.offset
            set(AssetState.Downloading(done, spec(asset).size))
            FileOutputStream(part, response.offset > 0).use { output ->
                val buffer = ByteArray(BUFFER)
                var reported = done
                while (true) {
                    ensureActive()
                    val read = response.stream.read(buffer)
                    if (read < 0) break
                    if (done + read > spec(asset).size) throw IOException("Longer than expected")
                    output.write(buffer, 0, read)
                    done += read
                    if (done - reported >= PROGRESS_STEP) {
                        reported = done
                        set(AssetState.Downloading(done, spec(asset).size))
                    }
                }
            }
        }
    }

    private fun initialState(asset: Asset): AssetState {
        val file = target(asset)
        // The checksum was checked on the way in; at start-up the size is enough.
        if (file.length() == spec(asset).size) return AssetState.Installed(file)
        return AssetState.Missing(partFile(asset).length())
    }

    private fun set(asset: Asset, state: AssetState) = mutableStates.update { it + (asset to state) }

    @Synchronized
    private fun report(asset: Asset, job: Job, state: AssetState) {
        if (jobs[asset] === job) set(asset, state)
    }

    private fun target(asset: Asset) = File(directory, spec(asset).fileName)

    private fun partFile(asset: Asset) = File(directory, spec(asset).fileName + ".part")

    private companion object {
        const val BUFFER = 64 * 1024
        const val PROGRESS_STEP = 512L * 1024
        const val SPACE_MARGIN = 50L * 1024 * 1024

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().toHex()
        }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
