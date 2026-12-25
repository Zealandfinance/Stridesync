package nz.stridesync.core.database.codec

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class ColumnarActivityStream(
    val sampleIntervalS: Int,
    val timestampS: FloatArray,
    val hrBpm: FloatArray,
    val speedMps: FloatArray,
    val cadenceSpm: FloatArray,
    val elevM: FloatArray,
    val gctMs: FloatArray,
    val voMm: FloatArray,
) {
    val size: Int get() = timestampS.size

    init {
        require(sampleIntervalS == 1 || sampleIntervalS == 5) {
            "sampleIntervalS must be 1 or 5, was $sampleIntervalS"
        }
        val n = timestampS.size
        require(
            hrBpm.size == n &&
                speedMps.size == n &&
                cadenceSpm.size == n &&
                elevM.size == n &&
                gctMs.size == n &&
                voMm.size == n,
        ) {
            "All columnar channels must have identical length $n"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ColumnarActivityStream) return false
        return sampleIntervalS == other.sampleIntervalS &&
            timestampS.contentEquals(other.timestampS) &&
            hrBpm.contentEquals(other.hrBpm) &&
            speedMps.contentEquals(other.speedMps) &&
            cadenceSpm.contentEquals(other.cadenceSpm) &&
            elevM.contentEquals(other.elevM) &&
            gctMs.contentEquals(other.gctMs) &&
            voMm.contentEquals(other.voMm)
    }

    override fun hashCode(): Int {
        var result = sampleIntervalS
        result = 31 * result + timestampS.contentHashCode()
        result = 31 * result + hrBpm.contentHashCode()
        result = 31 * result + speedMps.contentHashCode()
        result = 31 * result + cadenceSpm.contentHashCode()
        result = 31 * result + elevM.contentHashCode()
        result = 31 * result + gctMs.contentHashCode()
        result = 31 * result + voMm.contentHashCode()
        return result
    }
}

data class EncodedStreamBlob(
    val codec: String,
    val sampleIntervalS: Int,
    val blob: ByteArray,
)

/**
 * Columnar gzipped Float32 stream codec (GZIP_COL_F32_V1) for 7 channels:
 * timestamp_s, hr, speed_mps, cadence, elev_m, gct_ms, vo_mm.
 * Missing channel values are stored as Float.NaN. Supports 1 s or 5 s downsampling.
 */
object StreamBlobCodec {

    const val CODEC_NAME = "GZIP_COL_F32_V1"
    private const val MAGIC = 0x47434631 // "GCF1"
    private const val VERSION = 1
    private const val CHANNEL_COUNT = 7

    fun encode(
        stream: ColumnarActivityStream,
        targetIntervalS: Int = stream.sampleIntervalS,
    ): EncodedStreamBlob {
        require(targetIntervalS == 1 || targetIntervalS == 5) {
            "targetIntervalS must be 1 or 5, was $targetIntervalS"
        }
        val prepared = if (targetIntervalS == 5 && stream.sampleIntervalS == 1) {
            downsampleTo5s(stream)
        } else {
            stream
        }

        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gzip ->
            DataOutputStream(gzip).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeInt(prepared.sampleIntervalS)
                out.writeInt(prepared.size)
                out.writeInt(CHANNEL_COUNT)
                writeFloatArray(out, prepared.timestampS)
                writeFloatArray(out, prepared.hrBpm)
                writeFloatArray(out, prepared.speedMps)
                writeFloatArray(out, prepared.cadenceSpm)
                writeFloatArray(out, prepared.elevM)
                writeFloatArray(out, prepared.gctMs)
                writeFloatArray(out, prepared.voMm)
            }
        }
        return EncodedStreamBlob(
            codec = CODEC_NAME,
            sampleIntervalS = prepared.sampleIntervalS,
            blob = baos.toByteArray(),
        )
    }

    fun decode(blob: ByteArray): ColumnarActivityStream {
        DataInputStream(GZIPInputStream(ByteArrayInputStream(blob))).use { input ->
            val magic = input.readInt()
            require(magic == MAGIC) { "Invalid stream blob magic: $magic" }
            val version = input.readInt()
            require(version == VERSION) { "Unsupported stream blob version: $version" }
            val sampleIntervalS = input.readInt()
            val count = input.readInt()
            val channels = input.readInt()
            require(channels == CHANNEL_COUNT) { "Unexpected channel count: $channels" }

            val ts = readFloatArray(input, count)
            val hr = readFloatArray(input, count)
            val speed = readFloatArray(input, count)
            val cad = readFloatArray(input, count)
            val elev = readFloatArray(input, count)
            val gct = readFloatArray(input, count)
            val vo = readFloatArray(input, count)

            return ColumnarActivityStream(
                sampleIntervalS = sampleIntervalS,
                timestampS = ts,
                hrBpm = hr,
                speedMps = speed,
                cadenceSpm = cad,
                elevM = elev,
                gctMs = gct,
                voMm = vo,
            )
        }
    }

    fun downsampleTo5s(stream: ColumnarActivityStream): ColumnarActivityStream {
        val n = stream.size
        if (n == 0 || stream.sampleIntervalS == 5) {
            return stream.copy(sampleIntervalS = 5)
        }
        val bucketCount = (n + 4) / 5
        val ts = FloatArray(bucketCount)
        val hr = FloatArray(bucketCount)
        val speed = FloatArray(bucketCount)
        val cad = FloatArray(bucketCount)
        val elev = FloatArray(bucketCount)
        val gct = FloatArray(bucketCount)
        val vo = FloatArray(bucketCount)

        for (b in 0 until bucketCount) {
            val start = b * 5
            val end = minOf(start + 5, n)
            ts[b] = stream.timestampS[start]
            hr[b] = meanValid(stream.hrBpm, start, end)
            speed[b] = meanValid(stream.speedMps, start, end)
            cad[b] = meanValid(stream.cadenceSpm, start, end)
            elev[b] = meanValid(stream.elevM, start, end)
            gct[b] = meanValid(stream.gctMs, start, end)
            vo[b] = meanValid(stream.voMm, start, end)
        }
        return ColumnarActivityStream(
            sampleIntervalS = 5,
            timestampS = ts,
            hrBpm = hr,
            speedMps = speed,
            cadenceSpm = cad,
            elevM = elev,
            gctMs = gct,
            voMm = vo,
        )
    }

    private fun meanValid(arr: FloatArray, start: Int, end: Int): Float {
        var sum = 0.0
        var count = 0
        for (i in start until end) {
            val v = arr[i]
            if (!v.isNaN()) {
                sum += v
                count++
            }
        }
        return if (count > 0) (sum / count).toFloat() else Float.NaN
    }

    private fun writeFloatArray(out: DataOutputStream, arr: FloatArray) {
        for (v in arr) {
            out.writeFloat(v)
        }
    }

    private fun readFloatArray(input: DataInputStream, count: Int): FloatArray {
        return FloatArray(count) { input.readFloat() }
    }
}
