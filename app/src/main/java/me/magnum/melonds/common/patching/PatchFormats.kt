package me.magnum.melonds.common.patching

import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.CRC32

/**
 * Patch formats supported by NusaDS soft-patching. Every patcher reads the original ROM from [source] and writes the
 * patched ROM to [output]. Files are memory-mapped so that large NDS ROMs (up to 512 MB) don't have to fit in the
 * Java heap.
 */
enum class PatchFormat(val extensions: List<String>) {
    IPS(listOf("ips")),
    UPS(listOf("ups")),
    BPS(listOf("bps")),
    XDELTA(listOf("xdelta", "xdelta3", "vcdiff"));

    companion object {
        val allExtensions: List<String> = entries.flatMap { it.extensions }

        fun fromExtension(extension: String): PatchFormat? {
            val lower = extension.lowercase()
            return entries.firstOrNull { lower in it.extensions }
        }
    }
}

sealed class PatchException(message: String) : Exception(message) {
    class InvalidPatch(format: PatchFormat, reason: String) : PatchException("Invalid ${format.name} patch: $reason")
    class WrongSourceRom(format: PatchFormat) : PatchException("${format.name} patch was made for a different ROM")
    class Unsupported(reason: String) : PatchException(reason)
}

object PatchApplier {

    fun apply(format: PatchFormat, patch: ByteArray, source: File, output: File) {
        when (format) {
            PatchFormat.IPS -> applyIps(patch, source, output)
            PatchFormat.UPS -> applyUps(patch, source, output)
            PatchFormat.BPS -> applyBps(patch, source, output)
            PatchFormat.XDELTA -> applyVcdiff(patch, source, output)
        }
    }

    // ---------- IPS ----------

    private fun applyIps(patch: ByteArray, source: File, output: File) {
        val reader = PatchReader(patch, PatchFormat.IPS)
        if (!reader.matches("PATCH")) throw PatchException.InvalidPatch(PatchFormat.IPS, "missing PATCH header")
        reader.pos = 5

        // First pass: find the final size so the output can be mapped once.
        var finalSize = source.length()
        var truncateTo: Long? = null
        run {
            val scan = PatchReader(patch, PatchFormat.IPS).also { it.pos = 5 }
            while (true) {
                if (scan.remaining() < 3) throw PatchException.InvalidPatch(PatchFormat.IPS, "unexpected end of file")
                if (scan.matches("EOF")) {
                    scan.pos += 3
                    if (scan.remaining() >= 3) truncateTo = scan.readBE(3)
                    break
                }
                val offset = scan.readBE(3)
                var size = scan.readBE(2)
                if (size == 0L) {
                    size = scan.readBE(2)
                    scan.pos += 1
                } else {
                    scan.pos += size.toInt()
                }
                finalSize = maxOf(finalSize, offset + size)
            }
        }

        source.copyTo(output, overwrite = true)
        RandomAccessFile(output, "rw").use { raf ->
            raf.setLength(finalSize)
            val out = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, finalSize)
            while (!reader.matches("EOF")) {
                val offset = reader.readBE(3).toInt()
                val size = reader.readBE(2).toInt()
                if (size == 0) {
                    val runLength = reader.readBE(2).toInt()
                    val value = reader.readByte()
                    for (i in 0 until runLength) out.put(offset + i, value)
                } else {
                    out.position(offset)
                    out.put(patch, reader.pos, size)
                    reader.pos += size
                }
            }
            out.force()
            truncateTo?.let { raf.setLength(it) }
        }
    }

    // ---------- UPS ----------

    private fun applyUps(patch: ByteArray, source: File, output: File) {
        val reader = PatchReader(patch, PatchFormat.UPS)
        if (!reader.matches("UPS1")) throw PatchException.InvalidPatch(PatchFormat.UPS, "missing UPS1 header")
        if (patch.size < 16) throw PatchException.InvalidPatch(PatchFormat.UPS, "file too small")
        reader.pos = 4

        val sourceSize = reader.readVarint()
        val targetSize = reader.readVarint()
        val footer = patch.size - 12
        verifySourceCrc(PatchFormat.UPS, patch, source)
        if (source.length() != sourceSize) throw PatchException.WrongSourceRom(PatchFormat.UPS)

        source.copyTo(output, overwrite = true)
        RandomAccessFile(output, "rw").use { raf ->
            raf.setLength(targetSize)
            val out = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, targetSize)
            // Bytes past the original end must start as zero, not as leftover source data.
            for (i in sourceSize until targetSize) out.put(i.toInt(), 0.toByte())

            var outPos = 0L
            while (reader.pos < footer) {
                outPos += reader.readVarint()
                while (true) {
                    val x = reader.readByte()
                    if (x.toInt() == 0) {
                        outPos++
                        break
                    }
                    if (outPos < targetSize) {
                        val index = outPos.toInt()
                        out.put(index, (out.get(index).toInt() xor x.toInt()).toByte())
                    }
                    outPos++
                }
            }
            out.force()
        }
    }

    // ---------- BPS ----------

    private fun applyBps(patch: ByteArray, source: File, output: File) {
        val reader = PatchReader(patch, PatchFormat.BPS)
        if (!reader.matches("BPS1")) throw PatchException.InvalidPatch(PatchFormat.BPS, "missing BPS1 header")
        if (patch.size < 16) throw PatchException.InvalidPatch(PatchFormat.BPS, "file too small")
        reader.pos = 4

        val sourceSize = reader.readVarint()
        val targetSize = reader.readVarint()
        val metadataSize = reader.readVarint()
        reader.pos += metadataSize.toInt()
        verifySourceCrc(PatchFormat.BPS, patch, source)
        if (source.length() != sourceSize) throw PatchException.WrongSourceRom(PatchFormat.BPS)

        val footer = patch.size - 12
        mapReadOnly(source).let { src ->
            RandomAccessFile(output, "rw").use { raf ->
                raf.setLength(0)
                raf.setLength(targetSize)
                val out = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, targetSize)
                var outPos = 0
                var sourceRelative = 0L
                var targetRelative = 0L

                while (reader.pos < footer) {
                    val data = reader.readVarint()
                    val command = (data and 3).toInt()
                    val length = ((data shr 2) + 1).toInt()
                    if (outPos.toLong() + length > targetSize) throw PatchException.InvalidPatch(PatchFormat.BPS, "writes past target size")

                    when (command) {
                        0 -> { // SourceRead
                            for (i in 0 until length) out.put(outPos + i, src.get(outPos + i))
                            outPos += length
                        }
                        1 -> { // TargetRead
                            out.position(outPos)
                            out.put(patch, reader.pos, length)
                            reader.pos += length
                            outPos += length
                        }
                        2 -> { // SourceCopy
                            val offset = reader.readVarint()
                            sourceRelative += (if ((offset and 1L) == 1L) -1 else 1) * (offset shr 1)
                            for (i in 0 until length) out.put(outPos++, src.get((sourceRelative++).toInt()))
                        }
                        else -> { // TargetCopy, may overlap the bytes being written so copy one at a time
                            val offset = reader.readVarint()
                            targetRelative += (if ((offset and 1L) == 1L) -1 else 1) * (offset shr 1)
                            for (i in 0 until length) out.put(outPos++, out.get((targetRelative++).toInt()))
                        }
                    }
                }
                out.force()
            }
        }
    }

    private fun verifySourceCrc(format: PatchFormat, patch: ByteArray, source: File) {
        val footer = patch.size - 12
        val expected = (patch[footer].toLong() and 0xFF) or
                ((patch[footer + 1].toLong() and 0xFF) shl 8) or
                ((patch[footer + 2].toLong() and 0xFF) shl 16) or
                ((patch[footer + 3].toLong() and 0xFF) shl 24)
        val crc = CRC32()
        val buffer = ByteArray(1 shl 20)
        source.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                crc.update(buffer, 0, read)
            }
        }
        if (crc.value != expected) throw PatchException.WrongSourceRom(format)
    }

    // ---------- xdelta / VCDIFF (RFC 3284) ----------

    private const val VCD_SOURCE = 0x01
    private const val VCD_TARGET = 0x02
    private const val VCD_ADLER32 = 0x04 // xdelta3 extension
    private const val NEAR_SIZE = 4
    private const val SAME_SIZE = 3

    private const val NOOP = 0
    private const val ADD = 1
    private const val RUN = 2
    private const val COPY = 3

    private class CodeEntry(val type1: Int, val size1: Int, val mode1: Int, val type2: Int, val size2: Int, val mode2: Int)

    private val defaultCodeTable: Array<CodeEntry> by lazy { buildDefaultCodeTable() }

    private fun buildDefaultCodeTable(): Array<CodeEntry> {
        val table = ArrayList<CodeEntry>(256)
        table.add(CodeEntry(RUN, 0, 0, NOOP, 0, 0))
        table.add(CodeEntry(ADD, 0, 0, NOOP, 0, 0))
        for (size in 1..17) table.add(CodeEntry(ADD, size, 0, NOOP, 0, 0))
        for (mode in 0..8) {
            table.add(CodeEntry(COPY, 0, mode, NOOP, 0, 0))
            for (size in 4..18) table.add(CodeEntry(COPY, size, mode, NOOP, 0, 0))
        }
        for (mode in 0..5) {
            for (addSize in 1..4) for (copySize in 4..6) table.add(CodeEntry(ADD, addSize, 0, COPY, copySize, mode))
        }
        for (mode in 6..8) {
            for (addSize in 1..4) table.add(CodeEntry(ADD, addSize, 0, COPY, 4, mode))
        }
        for (mode in 0..8) table.add(CodeEntry(COPY, 4, mode, ADD, 1, 0))
        check(table.size == 256)
        return table.toTypedArray()
    }

    private fun applyVcdiff(patch: ByteArray, source: File, output: File) {
        val format = PatchFormat.XDELTA
        val reader = PatchReader(patch, format)
        if (patch.size < 5 || patch[0] != 0xD6.toByte() || patch[1] != 0xC3.toByte() || patch[2] != 0xC4.toByte()) {
            throw PatchException.InvalidPatch(format, "missing VCDIFF header")
        }
        reader.pos = 4
        val headerIndicator = reader.readByte().toInt() and 0xFF
        if ((headerIndicator and 0x01) != 0) {
            throw PatchException.Unsupported("This xdelta patch uses secondary compression. Re-create it with \"xdelta3 -S none\" or convert it to BPS.")
        }
        if ((headerIndicator and 0x02) != 0) throw PatchException.Unsupported("xdelta patches with a custom code table are not supported")
        if ((headerIndicator and 0x04) != 0) {
            val appHeaderLength = reader.readVcdInt()
            reader.pos += appHeaderLength.toInt()
        }

        val src = mapReadOnly(source)
        RandomAccessFile(output, "rw").use { out ->
            out.setLength(0)
            val near = LongArray(NEAR_SIZE)
            val same = LongArray(SAME_SIZE * 256)

            while (reader.remaining() > 0) {
                val windowIndicator = reader.readByte().toInt() and 0xFF
                var segment = ByteArray(0)
                if ((windowIndicator and (VCD_SOURCE or VCD_TARGET)) != 0) {
                    val segmentLength = reader.readVcdInt().toInt()
                    val segmentPosition = reader.readVcdInt()
                    segment = ByteArray(segmentLength)
                    if ((windowIndicator and VCD_SOURCE) != 0) {
                        if (segmentPosition + segmentLength > src.capacity()) throw PatchException.WrongSourceRom(format)
                        val view = src.duplicate()
                        view.position(segmentPosition.toInt())
                        view.get(segment)
                    } else {
                        out.seek(segmentPosition)
                        out.readFully(segment)
                        out.seek(out.length())
                    }
                }

                reader.readVcdInt() // length of the delta encoding
                val targetLength = reader.readVcdInt().toInt()
                val deltaIndicator = reader.readByte().toInt() and 0xFF
                if (deltaIndicator != 0) {
                    throw PatchException.Unsupported("This xdelta patch uses secondary compression. Re-create it with \"xdelta3 -S none\" or convert it to BPS.")
                }
                val dataLength = reader.readVcdInt().toInt()
                val instLength = reader.readVcdInt().toInt()
                val addrLength = reader.readVcdInt().toInt()
                if ((windowIndicator and VCD_ADLER32) != 0) reader.pos += 4

                val data = PatchReader(patch, format).also { it.pos = reader.pos }
                val instEnd = reader.pos + dataLength + instLength
                val inst = PatchReader(patch, format).also { it.pos = reader.pos + dataLength }
                val addr = PatchReader(patch, format).also { it.pos = instEnd }
                reader.pos = instEnd + addrLength

                val target = ByteArray(targetLength)
                var targetPos = 0
                near.fill(0)
                same.fill(0)
                var nextNear = 0
                val segmentLength = segment.size

                fun decodeAddress(here: Long, mode: Int): Long {
                    val address = when {
                        mode == 0 -> addr.readVcdInt()
                        mode == 1 -> here - addr.readVcdInt()
                        mode - 2 < NEAR_SIZE -> near[mode - 2] + addr.readVcdInt()
                        else -> {
                            val m = mode - (2 + NEAR_SIZE)
                            same[m * 256 + (addr.readByte().toInt() and 0xFF)]
                        }
                    }
                    near[nextNear] = address
                    nextNear = (nextNear + 1) % NEAR_SIZE
                    same[(address % (SAME_SIZE * 256)).toInt()] = address
                    return address
                }

                fun execute(type: Int, tableSize: Int, mode: Int) {
                    if (type == NOOP) return
                    val size = if (tableSize == 0) inst.readVcdInt().toInt() else tableSize
                    if (targetPos + size > targetLength) throw PatchException.InvalidPatch(format, "window overflow")
                    when (type) {
                        ADD -> {
                            System.arraycopy(patch, data.pos, target, targetPos, size)
                            data.pos += size
                            targetPos += size
                        }
                        RUN -> {
                            val value = data.readByte()
                            target.fill(value, targetPos, targetPos + size)
                            targetPos += size
                        }
                        COPY -> {
                            var from = decodeAddress((segmentLength + targetPos).toLong(), mode)
                            repeat(size) {
                                target[targetPos++] = if (from < segmentLength) {
                                    segment[from.toInt()]
                                } else {
                                    target[(from - segmentLength).toInt()]
                                }
                                from++
                            }
                        }
                    }
                }

                while (inst.pos < instEnd) {
                    val entry = defaultCodeTable[inst.readByte().toInt() and 0xFF]
                    execute(entry.type1, entry.size1, entry.mode1)
                    execute(entry.type2, entry.size2, entry.mode2)
                }
                out.seek(out.length())
                out.write(target, 0, targetPos)
            }
        }
    }

    private fun mapReadOnly(file: File): MappedByteBuffer {
        return RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
    }
}

private class PatchReader(private val data: ByteArray, private val format: PatchFormat) {
    var pos = 0

    fun remaining() = data.size - pos

    fun matches(text: String): Boolean {
        if (remaining() < text.length) return false
        return text.indices.all { data[pos + it] == text[it].code.toByte() }
    }

    fun readByte(): Byte {
        if (pos >= data.size) throw PatchException.InvalidPatch(format, "unexpected end of file")
        return data[pos++]
    }

    fun readBE(bytes: Int): Long {
        var value = 0L
        repeat(bytes) { value = (value shl 8) or (readByte().toLong() and 0xFF) }
        return value
    }

    /** Variable-length integer used by UPS and BPS (byuu's encoding). */
    fun readVarint(): Long {
        var value = 0L
        var shift = 1L
        while (true) {
            val x = readByte().toLong() and 0xFF
            value += (x and 0x7F) * shift
            if ((x and 0x80) != 0L) break
            shift = shift shl 7
            value += shift
        }
        return value
    }

    /** Big-endian base-128 integer used by VCDIFF. */
    fun readVcdInt(): Long {
        var value = 0L
        while (true) {
            val x = readByte().toLong() and 0xFF
            value = (value shl 7) or (x and 0x7F)
            if ((x and 0x80) == 0L) break
        }
        return value
    }
}
