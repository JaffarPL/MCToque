package app.toque.core.radio

/** Formats de flux que la radio décode elle-même : MP3 (MPEG audio couche III) et AAC en ADTS (AAC, AAC+). */
enum class AudioCodec { MP3, AAC }

/** En-tête d'une trame audio : [length] octets en tout, en-tête compris ([headerLength] octets). */
data class FrameHeader(
    val codec: AudioCodec,
    val length: Int,
    val headerLength: Int,
    val sampleRate: Int,
    val channels: Int,
    val samplesPerFrame: Int,
    /** AAC : profil ADTS (1 = AAC-LC), indice de fréquence et configuration des canaux. */
    val profile: Int = 0,
    val sampleRateIndex: Int = 0,
    val channelConfig: Int = 0,
) {
    /** Même flux : une trame d'un autre format, d'une autre fréquence ou d'un autre nombre de canaux n'en fait pas partie. */
    fun sameStream(o: FrameHeader) = codec == o.codec && sampleRate == o.sampleRate && channels == o.channels &&
        profile == o.profile && channelConfig == o.channelConfig

    /** AAC : « AudioSpecificConfig » de deux octets que demande le décodeur (csd-0). */
    fun aacConfig(): ByteArray {
        val objectType = profile + 1
        return byteArrayOf(
            ((objectType shl 3) or (sampleRateIndex shr 1)).toByte(),
            (((sampleRateIndex and 1) shl 7) or (channelConfig shl 3)).toByte(),
        )
    }
}

/**
 * Lecture des en-têtes de trames MP3 et ADTS. Le lecteur d'Android 6 du robot (MediaTek) passe plus de 20 s à
 * reconnaître le format d'un flux de radio avant de jouer ; la radio découpe donc elle-même le flux en trames
 * et les donne directement au décodeur.
 */
object AudioFrames {
    /** Octets à avoir pour lire n'importe quel en-tête. */
    const val MAX_HEADER = 9

    private val MP3_BITRATES_V1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val MP3_BITRATES_V2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val MP3_RATES = arrayOf(intArrayOf(11025, 12000, 8000), intArrayOf(0, 0, 0), intArrayOf(22050, 24000, 16000), intArrayOf(44100, 48000, 32000))
    val AAC_RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /** Format d'après l'en-tête Content-Type du serveur ; null s'il ne le dit pas. */
    fun codecFor(contentType: String?): AudioCodec? {
        val t = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return null
        return when (t) {
            "audio/mpeg", "audio/mp3", "audio/mpeg3", "audio/x-mpeg", "audio/x-mp3", "audio/mpg" -> AudioCodec.MP3
            "audio/aac", "audio/aacp", "audio/x-aac", "audio/x-aacp", "audio/aac-adts", "audio/vnd.dlna.adts" -> AudioCodec.AAC
            else -> null
        }
    }

    /** Format d'après celui que l'annuaire donne pour la station (« MP3 », « AAC », « AAC+ ») ; null sinon. */
    fun codecForName(name: String): AudioCodec? = when (name.trim().uppercase()) {
        "MP3" -> AudioCodec.MP3
        "AAC", "AAC+" -> AudioCodec.AAC
        else -> null
    }

    fun parse(codec: AudioCodec, b: ByteArray, o: Int, end: Int): FrameHeader? =
        if (codec == AudioCodec.MP3) mp3(b, o, end) else adts(b, o, end)

    /** En-tête MP3 (couche III) à [o], ou null. */
    fun mp3(b: ByteArray, o: Int, end: Int): FrameHeader? {
        if (end - o < 4) return null
        val b1 = b[o + 1].toInt() and 0xFF
        val b2 = b[o + 2].toInt() and 0xFF
        val b3 = b[o + 3].toInt() and 0xFF
        if (b[o].toInt() and 0xFF != 0xFF || b1 and 0xE0 != 0xE0) return null
        val version = (b1 shr 3) and 3 // 0 : MPEG 2.5, 1 : réservé, 2 : MPEG 2, 3 : MPEG 1
        if (version == 1 || (b1 shr 1) and 3 != 1) return null // couche III seulement
        val bitrateIndex = (b2 shr 4) and 0xF
        val rateIndex = (b2 shr 2) and 3
        if (bitrateIndex == 0 || bitrateIndex == 15 || rateIndex == 3) return null
        val mpeg1 = version == 3
        val bitrate = (if (mpeg1) MP3_BITRATES_V1 else MP3_BITRATES_V2)[bitrateIndex] * 1000
        val rate = MP3_RATES[version][rateIndex]
        val padding = (b2 shr 1) and 1
        val length = (if (mpeg1) 144 else 72) * bitrate / rate + padding
        val channels = if ((b3 shr 6) and 3 == 3) 1 else 2
        return FrameHeader(AudioCodec.MP3, length, 4, rate, channels, if (mpeg1) 1152 else 576)
    }

    /** En-tête ADTS (AAC) à [o], ou null. Une seule trame AAC par trame ADTS, mono ou stéréo. */
    fun adts(b: ByteArray, o: Int, end: Int): FrameHeader? {
        if (end - o < 7) return null
        val b1 = b[o + 1].toInt() and 0xFF
        val b2 = b[o + 2].toInt() and 0xFF
        val b3 = b[o + 3].toInt() and 0xFF
        val b4 = b[o + 4].toInt() and 0xFF
        val b5 = b[o + 5].toInt() and 0xFF
        val b6 = b[o + 6].toInt() and 0xFF
        if (b[o].toInt() and 0xFF != 0xFF || b1 and 0xF6 != 0xF0) return null
        val headerLength = if (b1 and 1 == 1) 7 else 9
        val profile = (b2 shr 6) and 3
        val rateIndex = (b2 shr 2) and 0xF
        val channelConfig = ((b2 and 1) shl 2) or ((b3 shr 6) and 3)
        val length = ((b3 and 3) shl 11) or (b4 shl 3) or ((b5 shr 5) and 7)
        if (profile == 3 || rateIndex >= AAC_RATES.size || channelConfig !in 1..2 || b6 and 3 != 0 || length <= headerLength) return null
        return FrameHeader(AudioCodec.AAC, length, headerLength, AAC_RATES[rateIndex], channelConfig, 1024, profile, rateIndex, channelConfig)
    }

    /** Format des premiers octets d'un flux : le premier qui donne deux trames de suite ; null si aucun. */
    fun detect(b: ByteArray, end: Int): AudioCodec? {
        for (o in 0 until end - MAX_HEADER) {
            for (codec in AudioCodec.values()) {
                val h = parse(codec, b, o, end) ?: continue
                val next = parse(codec, b, o + h.length, end) ?: continue
                if (h.sameStream(next)) return codec
            }
        }
        return null
    }
}

/** Une trame entière, en-tête compris. */
class AudioFrame(val header: FrameHeader, val data: ByteArray) {
    /** Ce que reçoit le décodeur : la trame MP3 entière, ou la trame AAC sans son en-tête ADTS. */
    val payloadOffset: Int get() = if (header.codec == AudioCodec.AAC) header.headerLength else 0
}

/**
 * Découpe un flux en trames. Le flux d'une radio commence au milieu d'une trame et peut sauter des octets :
 * on ne se cale que sur deux en-têtes qui se suivent, et on se recale dès qu'un en-tête ne va plus.
 */
class FrameSplitter(private val codec: AudioCodec) {
    private var buf = ByteArray(64 * 1024)
    private var start = 0
    private var end = 0
    private var locked: FrameHeader? = null

    /** Octets écartés depuis la dernière trame : beaucoup, ce n'est pas un flux de ce format. */
    var skipped = 0
        private set

    fun feed(data: ByteArray, off: Int = 0, len: Int = data.size) {
        if (end + len > buf.size) {
            System.arraycopy(buf, start, buf, 0, end - start)
            end -= start
            start = 0
            if (end + len > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, end + len))
        }
        System.arraycopy(data, off, buf, end, len)
        end += len
    }

    /** La trame suivante, ou null s'il faut d'abord d'autres octets. */
    fun next(): AudioFrame? {
        while (end - start >= AudioFrames.MAX_HEADER) {
            val h = AudioFrames.parse(codec, buf, start, end)
            val lock = locked
            val ok = when {
                h == null -> false
                lock != null -> h.sameStream(lock)
                else -> {
                    // Pas encore calé : l'en-tête suivant doit être là, et du même flux.
                    if (end - start < h.length + AudioFrames.MAX_HEADER) return null
                    val next = AudioFrames.parse(codec, buf, start + h.length, end)
                    next != null && h.sameStream(next)
                }
            }
            if (!ok) {
                locked = null
                start++
                skipped++
                continue
            }
            h!!
            if (end - start < h.length) return null
            locked = h
            skipped = 0
            val frame = AudioFrame(h, buf.copyOfRange(start, start + h.length))
            start += h.length
            return frame
        }
        return null
    }
}
