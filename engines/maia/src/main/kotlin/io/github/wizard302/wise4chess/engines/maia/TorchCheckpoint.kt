package io.github.wizard302.wise4chess.engines.maia

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One float32 tensor of a checkpoint: where its data starts in the file, and its shape. */
data class TensorInfo(val offset: Long, val shape: List<Int>) {
    val count: Long get() = shape.fold(1L) { acc, size -> acc * size }
}

/**
 * Reads the tensor directory of a PyTorch checkpoint (`torch.save` of a state dict): a zip
 * archive whose `data.pkl` names each tensor and whose `data/<key>` entries hold the raw
 * values. Only what such files contain is understood: no code from the file is ever run, and
 * anything unexpected is an [IOException]. The tensor data itself is left in the file.
 */
object TorchCheckpoint {
    fun read(file: File): Map<String, TensorInfo> = RandomAccessFile(file, "r").use { read(it) }

    private fun read(raf: RandomAccessFile): Map<String, TensorInfo> {
        val entries = ZipDirectory.read(raf)
        val pickle = entries.keys.singleOrNull { it.endsWith("/data.pkl") || it == "data.pkl" }
            ?: throw IOException("Not a PyTorch checkpoint: no data.pkl")
        val prefix = pickle.removeSuffix("data.pkl")
        entries[prefix + "byteorder"]?.let { entry ->
            val order = String(entry.bytes(raf)).trim()
            if (order != "little") throw IOException("Unsupported byte order: $order")
        }
        val root = Unpickler(entries.getValue(pickle).bytes(raf)).load()
        val dict = root as? Map<*, *> ?: throw IOException("The checkpoint is not a state dict")
        val result = LinkedHashMap<String, TensorInfo>()
        for ((key, value) in dict) {
            val name = key as? String ?: throw IOException("Unexpected key $key")
            val tensor = value as? Unpickler.Tensor ?: throw IOException("$name is not a tensor")
            if (tensor.storage.type != "FloatStorage") throw IOException("$name is ${tensor.storage.type}, not float32")
            val entry = entries[prefix + "data/" + tensor.storage.key] ?: throw IOException("$name: storage missing")
            val info = TensorInfo(entry.dataOffset(raf) + 4L * tensor.offset, tensor.shape)
            // Contiguous, row-major, and inside its storage: the C++ side reads it as it lies.
            var expected = 1L
            for (i in tensor.shape.indices.reversed()) {
                if (tensor.shape[i] != 1 && tensor.stride[i].toLong() != expected) throw IOException("$name is not contiguous")
                expected *= tensor.shape[i]
            }
            if (tensor.offset + info.count > tensor.storage.count || 4L * (tensor.offset + info.count) > entry.size) {
                throw IOException("$name lies outside its storage")
            }
            result[name] = info
        }
        return result
    }

    private class ZipEntry(val localHeader: Long, val size: Long, val method: Int) {
        fun dataOffset(raf: RandomAccessFile): Long {
            val header = ByteArray(30)
            raf.seek(localHeader)
            raf.readFully(header)
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (buffer.getInt(0) != 0x04034b50) throw IOException("Broken zip entry")
            if (method != 0) throw IOException("Compressed zip entry")
            return localHeader + 30 + (buffer.getShort(26).toInt() and 0xffff) + (buffer.getShort(28).toInt() and 0xffff)
        }

        fun bytes(raf: RandomAccessFile): ByteArray {
            if (size > 64L * 1024 * 1024) throw IOException("Zip entry too large")
            val bytes = ByteArray(size.toInt())
            raf.seek(dataOffset(raf))
            raf.readFully(bytes)
            return bytes
        }
    }

    /** The central directory of a zip file, zip64 included; torch never compresses. */
    private object ZipDirectory {
        fun read(raf: RandomAccessFile): Map<String, ZipEntry> {
            val length = raf.length()
            val tailSize = minOf(length, 65_557L).toInt()
            val tail = ByteArray(tailSize)
            raf.seek(length - tailSize)
            raf.readFully(tail)
            val t = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
            val end = (tailSize - 22 downTo 0).firstOrNull { t.getInt(it) == 0x06054b50 }
                ?: throw IOException("Not a zip file")
            var count = (t.getShort(end + 10).toInt() and 0xffff).toLong()
            var dirSize = t.getInt(end + 12).toLong() and 0xffffffffL
            var dirOffset = t.getInt(end + 16).toLong() and 0xffffffffL
            // A zip64 locator sits just before the end record when the sizes did not fit.
            if (end >= 20 && t.getInt(end - 20) == 0x07064b50) {
                val record = ByteArray(56)
                raf.seek(t.getLong(end - 12))
                raf.readFully(record)
                val r = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
                if (r.getInt(0) != 0x06064b50) throw IOException("Broken zip64 record")
                count = r.getLong(32)
                dirSize = r.getLong(40)
                dirOffset = r.getLong(48)
            }
            if (dirSize > 16L * 1024 * 1024 || dirOffset + dirSize > length) throw IOException("Broken zip directory")
            val dir = ByteArray(dirSize.toInt())
            raf.seek(dirOffset)
            raf.readFully(dir)
            val d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN)
            val result = LinkedHashMap<String, ZipEntry>()
            var p = 0
            repeat(count.toInt()) {
                if (d.getInt(p) != 0x02014b50) throw IOException("Broken zip directory")
                val method = d.getShort(p + 10).toInt() and 0xffff
                var size = d.getInt(p + 24).toLong() and 0xffffffffL
                var offset = d.getInt(p + 42).toLong() and 0xffffffffL
                val nameLength = d.getShort(p + 28).toInt() and 0xffff
                val extraLength = d.getShort(p + 30).toInt() and 0xffff
                val commentLength = d.getShort(p + 32).toInt() and 0xffff
                val name = String(dir, p + 46, nameLength, Charsets.UTF_8)
                // Zip64 extra field: the values that overflowed, in order.
                var e = p + 46 + nameLength
                val extraEnd = e + extraLength
                while (e + 4 <= extraEnd) {
                    val id = d.getShort(e).toInt() and 0xffff
                    val len = d.getShort(e + 2).toInt() and 0xffff
                    if (id == 1) {
                        var q = e + 4
                        val uncompressed = d.getInt(p + 24).toLong() and 0xffffffffL
                        if (uncompressed == 0xffffffffL) size = d.getLong(q).also { q += 8 }
                        if ((d.getInt(p + 20).toLong() and 0xffffffffL) == 0xffffffffL) q += 8
                        if (offset == 0xffffffffL) offset = d.getLong(q)
                    }
                    e += 4 + len
                }
                result[name] = ZipEntry(offset, size, method)
                p += 46 + nameLength + extraLength + commentLength
            }
            return result
        }
    }
}

/**
 * Just enough of Python's unpickler for a state dict of tensors (pickle protocol 2): builds
 * tensors, dicts, tuples and plain values, and refuses everything else.
 */
internal class Unpickler(private val data: ByteArray) {
    data class Global(val module: String, val name: String)

    data class Storage(val type: String, val key: String, val count: Long)

    class Tensor(val storage: Storage, val offset: Long, val shape: List<Int>, val stride: List<Int>)

    private object Mark

    private val stack = ArrayList<Any?>()
    private val memo = HashMap<Int, Any?>()
    private var pos = 0

    fun load(): Any? {
        while (true) {
            when (val op = u8()) {
                0x80 -> u8() // PROTO
                '}'.code -> push(LinkedHashMap<Any?, Any?>()) // EMPTY_DICT
                ']'.code -> push(ArrayList<Any?>()) // EMPTY_LIST
                ')'.code -> push(emptyList<Any?>()) // EMPTY_TUPLE
                '('.code -> push(Mark) // MARK
                'q'.code -> memo[u8()] = top() // BINPUT
                'r'.code -> memo[i32()] = top() // LONG_BINPUT
                'h'.code -> push(memo.getOrElse(u8()) { fail("bad memo") }) // BINGET
                'j'.code -> push(memo.getOrElse(i32()) { fail("bad memo") }) // LONG_BINGET
                'X'.code -> push(String(bytes(i32()), Charsets.UTF_8)) // BINUNICODE
                'c'.code -> push(Global(line(), line())) // GLOBAL
                'K'.code -> push(u8().toLong()) // BININT1
                'M'.code -> push((u8() or (u8() shl 8)).toLong()) // BININT2
                'J'.code -> push(i32().toLong()) // BININT
                0x8a -> push(long1()) // LONG1
                'G'.code -> push(java.lang.Double.longBitsToDouble(be64())) // BINFLOAT
                'N'.code -> push(null) // NONE
                0x88 -> push(true) // NEWTRUE
                0x89 -> push(false) // NEWFALSE
                't'.code -> push(popToMark()) // TUPLE
                0x85 -> push(listOf(pop())) // TUPLE1
                0x86 -> { val b = pop(); val a = pop(); push(listOf(a, b)) } // TUPLE2
                0x87 -> { val c = pop(); val b = pop(); val a = pop(); push(listOf(a, b, c)) } // TUPLE3
                'a'.code -> { val v = pop(); list(top()).add(v) } // APPEND
                'e'.code -> { val items = popToMark(); list(top()).addAll(items) } // APPENDS
                's'.code -> { val v = pop(); val k = pop(); dict(top())[k] = v } // SETITEM
                'u'.code -> { // SETITEMS
                    val items = popToMark()
                    val target = dict(top())
                    for (i in items.indices step 2) target[items[i]] = items[i + 1]
                }
                'Q'.code -> push(persistent(pop())) // BINPERSID
                'R'.code -> { val args = pop(); val callable = pop(); push(reduce(callable, args)) } // REDUCE
                'b'.code -> pop() // BUILD: state of an OrderedDict or a tensor's metadata, unused
                '.'.code -> return pop() // STOP
                else -> fail("unsupported pickle opcode 0x${op.toString(16)}")
            }
        }
    }

    private fun persistent(id: Any?): Storage {
        val parts = id as? List<*> ?: fail("bad storage id")
        if (parts.size < 5 || parts[0] != "storage") fail("bad storage id")
        val type = (parts[1] as? Global ?: fail("bad storage type")).name
        return Storage(type, parts[2] as? String ?: fail("bad storage key"), parts[4] as? Long ?: fail("bad storage size"))
    }

    private fun reduce(callable: Any?, args: Any?): Any? {
        val global = callable as? Global ?: fail("cannot call $callable")
        val list = args as? List<*> ?: fail("bad arguments")
        return when ("${global.module}.${global.name}") {
            "collections.OrderedDict" -> LinkedHashMap<Any?, Any?>()
            "torch._utils._rebuild_tensor_v2" -> Tensor(
                storage = list[0] as? Storage ?: fail("bad tensor storage"),
                offset = list[1] as? Long ?: fail("bad tensor offset"),
                shape = ints(list[2]),
                stride = ints(list[3]),
            )
            else -> fail("unsupported object ${global.module}.${global.name}")
        }
    }

    private fun ints(value: Any?): List<Int> = (value as? List<*> ?: fail("bad shape")).map { (it as? Long ?: fail("bad shape")).toInt() }

    @Suppress("UNCHECKED_CAST")
    private fun list(value: Any?): MutableList<Any?> = value as? MutableList<Any?> ?: fail("not a list")

    @Suppress("UNCHECKED_CAST")
    private fun dict(value: Any?): MutableMap<Any?, Any?> = value as? MutableMap<Any?, Any?> ?: fail("not a dict")

    private fun push(value: Any?) {
        stack.add(value)
    }

    private fun pop(): Any? = if (stack.isEmpty()) fail("stack underflow") else stack.removeAt(stack.size - 1)

    private fun top(): Any? = if (stack.isEmpty()) fail("empty stack") else stack[stack.size - 1]

    private fun popToMark(): List<Any?> {
        val mark = stack.lastIndexOf(Mark)
        if (mark < 0) fail("no mark")
        val items = ArrayList(stack.subList(mark + 1, stack.size))
        while (stack.size > mark) stack.removeAt(stack.size - 1)
        return items
    }

    private fun u8(): Int {
        if (pos >= data.size) throw EOFException("pickle ended early")
        return data[pos++].toInt() and 0xff
    }

    private fun i32(): Int = u8() or (u8() shl 8) or (u8() shl 16) or (u8() shl 24)

    private fun be64(): Long {
        var v = 0L
        repeat(8) { v = (v shl 8) or u8().toLong() }
        return v
    }

    private fun long1(): Long {
        val n = u8()
        if (n > 8) fail("integer too large")
        var v = 0L
        for (i in 0 until n) v = v or (u8().toLong() shl (8 * i))
        if (n in 1..7 && v and (1L shl (8 * n - 1)) != 0L) v -= 1L shl (8 * n)
        return v
    }

    private fun bytes(n: Int): ByteArray {
        if (n < 0 || pos + n > data.size) throw EOFException("pickle ended early")
        return data.copyOfRange(pos, pos + n).also { pos += n }
    }

    private fun line(): String {
        val end = (pos until data.size).firstOrNull { data[it] == '\n'.code.toByte() } ?: throw EOFException("pickle ended early")
        return String(data, pos, end - pos, Charsets.UTF_8).also { pos = end + 1 }
    }

    private fun fail(message: String): Nothing = throw IOException("Unreadable checkpoint: $message")
}
