package info.dspin.app.record

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Пишем аудио в WAV (16 бит PCM, моно) и дополняем его заголовок по мере записи.
 * Такой файл можно отдать в ASR DeepSeek как есть: поддерживается WAV 16 бит PCM.
 */
class WavWriter(
    val file: File,
    private val sampleRate: Int = 16_000,
    private val channels: Int = 1,
) {
    private val raf: RandomAccessFile
    private var dataBytes: Long = 0

    init {
        file.parentFile?.mkdirs()
        raf = RandomAccessFile(file, "rw")
        raf.setLength(0)
        writeHeader(0)
    }

    private fun writeHeader(dataLen: Long) {
        val byteRate = sampleRate * channels * 2
        val buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt((36 + dataLen).toInt())
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort((channels * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataLen.toInt())
        raf.seek(0)
        raf.write(buf.array())
    }

    @Synchronized
    fun write(data: ByteArray, len: Int) {
        if (len <= 0) return
        // дописываем всегда в конец данных, заголовок переписывается отдельно
        raf.seek(44 + dataBytes)
        raf.write(data, 0, len)
        dataBytes += len
    }

    @Synchronized
    fun finish() {
        try {
            writeHeader(dataBytes)
            raf.close()
        } catch (_: Exception) {
        }
    }

    private var headerTick = 0

    /** Достаточно ли длинный файл, чтобы его сохранять. */
    fun durationMs(): Long = (dataBytes / (2L * channels)) * 1000 / sampleRate

    companion object {
        private val nameFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

        fun segmentName(startMs: Long, manual: Boolean = false): String {
            val d = Date(startMs)
            val ms = (startMs % 1000).toString().padStart(3, '0')
            return "${nameFmt.format(d)}_$ms${if (manual) "_m" else ""}.wav"
        }
    }
}

object Wav {
    /** Длительность WAV-файла по заголовку. */
    fun durationMs(file: File): Long {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(44)
                raf.readFully(buf)
                val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                val rate = bb.getInt(24)
                // data chunk начинается на 44 байте; длину читаем по смещению 40
                val dataLen = Integer.toUnsignedLong(bb.getInt(40))
                if (rate <= 0) 0 else dataLen / 2 * 1000 / rate
            }
        } catch (_: Exception) {
            0
        }
    }

    fun validate(file: File): String? {
        if (!file.exists()) return "File not found"
        val dataLen = try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 44) return "Too small: ${raf.length()} bytes"
                val buf = ByteArray(44)
                raf.readFully(buf)
                Integer.toUnsignedLong(ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).getInt(40))
            }
        } catch (e: Exception) {
            return "Unreadable: ${e.message}"
        }
        if (dataLen == 0L) return "No audio data in file"
        return null
    }
}

class FileSink(private val w: WavWriter) {
    fun write(data: ByteArray, off: Int, len: Int) {
        if (off == 0) w.write(data, len) else {
            val copy = data.copyOfRange(off, off + len)
            w.write(copy, copy.size)
        }
    }
}

fun ByteArray.pcm16Energy(): Double {
    if (size < 2) return 0.0
    val bb = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    var sum = 0.0
    var n = 0
    while (bb.remaining() >= 2) {
        val s = bb.short.toInt()
        sum += (s.toDouble() * s)
        n++
    }
    return if (n == 0) 0.0 else sum / n
}

fun ByteArray.toWavBytes(sampleRate: Int = 16_000): ByteArray {
    val n = size
    val out = ByteArray(44 + n)
    val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray())
    bb.putInt(36 + n)
    bb.put("WAVE".toByteArray())
    bb.put("fmt ".toByteArray())
    bb.putInt(16)
    bb.putShort(1)
    bb.putShort(1)
    bb.putInt(sampleRate)
    bb.putInt(sampleRate * 2)
    bb.putShort(2)
    bb.putShort(16)
    bb.put("data".toByteArray())
    bb.putInt(n)
    System.arraycopy(this, 0, out, 44, n)
    return out
}

/** Простое сохранение несжатых данных (для записи фрагмента). */
fun writeFileBytes(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    FileOutputStream(file).use { it.write(bytes) }
}
