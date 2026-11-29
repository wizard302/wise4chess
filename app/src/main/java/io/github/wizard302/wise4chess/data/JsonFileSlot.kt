package io.github.wizard302.wise4chess.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * One value kept on disk as JSON: read once at start, written in the background whenever it
 * changes. Saving is best effort; a file that cannot be read counts as empty.
 */
open class JsonFileSlot<T : Any>(
    private val file: File,
    private val serializer: KSerializer<T>,
    scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val initial = read()
    private val state = MutableStateFlow(initial)

    /** The stored value, or null if there is none. */
    val current: StateFlow<T?> = state

    init {
        // Writes happen off the main thread; when changes come quickly only the latest counts.
        // What is on disk is tracked explicitly: a save may well arrive before this collector
        // has started, and must not be mistaken for the value read at start-up.
        scope.launch(Dispatchers.IO) {
            var onDisk = initial
            state.collect { value ->
                if (value != onDisk) {
                    write(value)
                    onDisk = value
                }
            }
        }
    }

    /** Stores [value]; null forgets it. */
    fun save(value: T?) {
        state.value = value
    }

    private fun read(): T? =
        try {
            if (file.exists()) json.decodeFromString(serializer, file.readText()) else null
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null // written by a version that stored it differently: start clean
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun write(value: T?) {
        try {
            if (value == null) {
                file.delete()
            } else {
                // Written beside the file and moved over it, so a crash never leaves half of it.
                val temporary = File(file.parentFile, file.name + ".tmp")
                temporary.writeText(json.encodeToString(serializer, value))
                if (!temporary.renameTo(file)) {
                    file.delete()
                    temporary.renameTo(file)
                }
            }
        } catch (_: IOException) {
            // Saving is best effort; the app goes on.
        }
    }
}
