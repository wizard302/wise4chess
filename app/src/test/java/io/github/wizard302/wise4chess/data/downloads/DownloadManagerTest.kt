package io.github.wizard302.wise4chess.data.downloads

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadManagerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val content = Random(7).nextBytes(300_000)
    private val spec = FileSpec("net.bin", content.size.toLong(), sha256(content), listOf("https://a/net", "https://b/net"))
    private val requests = ArrayList<Pair<String, Long>>()

    @After
    fun tearDown() = scope.cancel()

    /** Serves [bytes] for each URL; ranges are honoured unless [ranges] is false; dies after [failAt] bytes. */
    private fun server(
        bytes: Map<String, ByteArray> = mapOf("https://a/net" to content, "https://b/net" to content),
        ranges: Boolean = true,
        failAt: Long = Long.MAX_VALUE,
    ) = Fetcher { url, from ->
        synchronized(requests) { requests.add(url to from) }
        val body = bytes[url] ?: throw IOException("404")
        val offset = if (ranges) from else 0L
        val stream = object : InputStream() {
            var position = offset.toInt()
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (position >= failAt) throw IOException("connection lost")
                if (position >= body.size) return -1
                val n = minOf(len, body.size - position, (failAt - position).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                System.arraycopy(body, position, b, off, n)
                position += n
                return n
            }
        }
        FetchResponse(offset, stream)
    }

    private fun manager(fetcher: Fetcher, free: Long = Long.MAX_VALUE) =
        DownloadManager(folder.root, scope, fetcher, { free }, { spec })

    private fun DownloadManager.await(asset: Asset = Asset.MAIA_5M, done: (AssetState) -> Boolean): AssetState = runBlocking {
        withTimeout(10_000) { states.first { done(it.getValue(asset)) }.getValue(asset) }
    }

    private val finished = { state: AssetState -> state is AssetState.Installed || state is AssetState.Failed }

    @Test
    fun downloadsChecksAndInstalls() {
        val downloads = manager(server())
        downloads.download(Asset.MAIA_5M)
        val state = downloads.await(done = finished)
        assertEquals(AssetState.Installed(File(folder.root, "net.bin")), state)
        assertArrayEquals(content, File(folder.root, "net.bin").readBytes())
        assertEquals(File(folder.root, "net.bin"), downloads.file(Asset.MAIA_5M))
        // A new start finds it by its size.
        assertEquals(File(folder.root, "net.bin"), manager(server()).file(Asset.MAIA_5M))
    }

    @Test
    fun resumesWhereTheConnectionBroke() {
        val broken = manager(server(bytes = mapOf("https://a/net" to content), failAt = 100_000))
        broken.download(Asset.MAIA_5M)
        val failed = broken.await(done = finished) as AssetState.Failed
        assertEquals(DownloadProblem.NETWORK, failed.problem)
        assertEquals(100_000L, failed.partial)

        requests.clear()
        val again = manager(server())
        assertEquals(AssetState.Missing(100_000), again.states.value.getValue(Asset.MAIA_5M))
        again.download(Asset.MAIA_5M)
        assertEquals(AssetState.Installed(File(folder.root, "net.bin")), again.await(done = finished))
        assertEquals(listOf("https://a/net" to 100_000L), requests)
        assertArrayEquals(content, File(folder.root, "net.bin").readBytes())
    }

    @Test
    fun startsOverWhenTheServerIgnoresTheRange() {
        manager(server(bytes = mapOf("https://a/net" to content), failAt = 50_000)).run {
            download(Asset.MAIA_5M)
            await(done = finished)
        }
        val again = manager(server(ranges = false))
        again.download(Asset.MAIA_5M)
        assertEquals(AssetState.Installed(File(folder.root, "net.bin")), again.await(done = finished))
        assertArrayEquals(content, File(folder.root, "net.bin").readBytes())
    }

    @Test
    fun aMirrorWithTheWrongFileIsSkipped() {
        val wrong = content.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
        val downloads = manager(server(bytes = mapOf("https://a/net" to wrong, "https://b/net" to content)))
        downloads.download(Asset.MAIA_5M)
        assertEquals(AssetState.Installed(File(folder.root, "net.bin")), downloads.await(done = finished))
        assertEquals(listOf("https://a/net" to 0L, "https://b/net" to 0L), requests)
    }

    @Test
    fun onlyWrongFilesMeansCorrupt() {
        val wrong = content.copyOf().also { it[0] = (it[0] + 1).toByte() }
        val downloads = manager(server(bytes = mapOf("https://a/net" to wrong, "https://b/net" to wrong)))
        downloads.download(Asset.MAIA_5M)
        assertEquals(AssetState.Failed(DownloadProblem.CORRUPT, 0), downloads.await(done = finished))
        assertNull(downloads.file(Asset.MAIA_5M))
    }

    @Test
    fun refusesWithoutSpace() {
        val downloads = manager(server(), free = 1_000)
        downloads.download(Asset.MAIA_5M)
        assertEquals(AssetState.Failed(DownloadProblem.NO_SPACE, 0), downloads.await(done = finished))
        assertEquals(emptyList<Pair<String, Long>>(), requests)
    }

    @Test
    fun importsAFileItRecognises() = runBlocking {
        val downloads = manager(server())
        assertNull(downloads.import { ByteArrayInputStream(content.copyOf(1000)) })
        assertNull(downloads.file(Asset.MAIA_5M))
        val asset = downloads.import { ByteArrayInputStream(content) }
        // Every asset has the same fake spec here, so the first one is found.
        assertEquals(Asset.entries.first(), asset)
        assertArrayEquals(content, File(folder.root, "net.bin").readBytes())
        assertEquals(listOf("net.bin"), folder.root.list()!!.toList())
    }

    @Test
    fun deletingRemovesTheFile() {
        val downloads = manager(server())
        downloads.download(Asset.MAIA_5M)
        downloads.await(done = finished)
        downloads.delete(Asset.MAIA_5M)
        assertEquals(AssetState.Missing(), downloads.states.value.getValue(Asset.MAIA_5M))
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
