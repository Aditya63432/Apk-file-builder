package com.freevoice.studio

import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.BufferedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object Wav {
    /** Linear resampling: good enough for speech. */
    fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || x.isEmpty()) return x
        val n = (x.size.toLong() * to / from).toInt()
        val out = FloatArray(n)
        val step = (x.size - 1).toDouble() / max(1, n - 1)
        for (i in 0 until n) {
            val pos = i * step
            val j = pos.toInt()
            val frac = (pos - j).toFloat()
            val a = x[j]
            val b = x[min(j + 1, x.size - 1)]
            out[i] = a + (b - a) * frac
        }
        return out
    }

    fun normalize(x: FloatArray, peak: Float = 0.9f) {
        var m = 1e-6f
        for (v in x) m = max(m, abs(v))
        val g = peak / m
        for (i in x.indices) x[i] *= g
    }

    fun write(file: File, samples: FloatArray, sampleRate: Int) {
        val dataLen = samples.size * 2
        DataOutputStream(BufferedOutputStream(FileOutputStream(file))).use { out ->
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + dataLen); h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1)
            h.putInt(sampleRate); h.putInt(sampleRate * 2); h.putShort(2); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(dataLen)
            out.write(h.array())
            val buf = ByteBuffer.allocate(dataLen).order(ByteOrder.LITTLE_ENDIAN)
            for (v in samples) buf.putShort((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            out.write(buf.array())
        }
    }

    /** Reads 16-bit PCM WAV (what Android's phone voices produce). Returns samples + rate. */
    fun read(file: File): Pair<FloatArray, Int> {
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var rate = 16000
        var channels = 1
        var bits = 16
        var pos = 12
        while (pos + 8 <= b.limit()) {
            val id = String(ByteArray(4) { b.get(pos + it) })
            val len = b.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt ") {
                channels = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
            } else if (id == "data") {
                val end = min(b.limit(), body + if (len <= 0) b.limit() else len)
                if (bits != 16) throw IllegalStateException("Unsupported WAV ($bits-bit)")
                val frames = (end - body) / (2 * channels)
                val out = FloatArray(frames)
                for (i in 0 until frames) {
                    var s = 0f
                    for (c in 0 until channels) s += b.getShort(body + (i * channels + c) * 2) / 32768f
                    out[i] = s / channels
                }
                return out to rate
            }
            pos = body + len + (len and 1)
        }
        return FloatArray(0) to rate
    }
}
