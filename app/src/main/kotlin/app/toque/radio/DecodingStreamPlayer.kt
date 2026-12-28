package app.toque.radio

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import app.toque.Http
import app.toque.core.radio.AudioCodec
import app.toque.core.radio.AudioFrame
import app.toque.core.radio.AudioFrames
import app.toque.core.radio.FrameSplitter
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lecteur d'un flux MP3 ou AAC (ADTS) qui découpe lui-même le flux en trames ([FrameSplitter]) et les donne au
 * décodeur d'Android ([MediaCodec]), le son allant à un [AudioTrack].
 *
 * Pourquoi pas [android.media.MediaPlayer] : sur le Connect (Android 6, MediaTek), il essaie tous ses formats
 * avant de jouer un flux HTTP et lit pour cela quelque 400 Ko, soit près d'une minute pour un flux à 48 kb/s.
 * Ici le son part dès qu'une seconde et demie de flux est arrivée.
 *
 * Deux fils : l'un lit le réseau dans une file, l'autre décode et joue ; la file absorbe les à-coups du Wi-Fi.
 * [release] rend la main aussitôt.
 */
class DecodingStreamPlayer(
    private val url: String,
    private val hint: AudioCodec?,
    volume: Float,
    private val events: StreamPlayer.Events,
) : StreamPlayer {
    @Volatile private var released = false
    @Volatile private var gain = volume
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var track: AudioTrack? = null
    private val failed = AtomicBoolean(false)

    private val queue = LinkedBlockingQueue<ByteArray>(QUEUE_CHUNKS)
    private val queuedBytes = AtomicInteger(0)
    @Volatile private var endOfStream = false

    init {
        Thread({ readNetwork() }, "toque-radio-net").apply { isDaemon = true }.start()
    }

    override fun setVolume(v: Float) {
        gain = v
        try {
            @Suppress("DEPRECATION")
            track?.setStereoVolume(v, v)
        } catch (_: IllegalStateException) {
        }
    }

    override fun release() {
        if (released) return
        released = true
        val c = connection
        // Fermer la connexion débloque la lecture en cours ; sur Android 6, cela peut prendre un moment.
        if (c != null) RELEASER.execute { try { c.disconnect() } catch (_: Exception) {} }
    }

    private fun fail() {
        if (!released && failed.compareAndSet(false, true)) events.lost()
    }

    // ------------------------------------------------------------------ réseau

    private fun open(): HttpURLConnection {
        var target = url
        // Les redirections de http vers https ne sont pas suivies d'elles-mêmes.
        repeat(MAX_REDIRECTS) {
            val c = URL(target).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", Http.userAgent)
            c.setRequestProperty("Accept", "*/*")
            connection = c
            val code = c.responseCode
            if (code in 300..399) {
                val next = c.getHeaderField("Location") ?: throw IOException("redirect without location")
                c.disconnect()
                target = URL(URL(target), next).toString()
                return@repeat
            }
            if (code !in 200..299) throw IOException("HTTP $code")
            return c
        }
        throw IOException("too many redirects")
    }

    private fun readNetwork() {
        try {
            val c = open()
            if (released) return
            val codec = AudioFrames.codecFor(c.contentType) ?: hint
            val kbps = c.getHeaderField("icy-br")?.substringBefore(',')?.trim()?.toIntOrNull()?.takeIf { it in 8..640 } ?: 128
            val prebuffer = (kbps * 1000 / 8 * PREBUFFER_MS / 1000).coerceIn(MIN_PREBUFFER, MAX_PREBUFFER)
            Thread({ decode(codec, prebuffer) }, "toque-radio-son").apply { isDaemon = true }.start()
            val input = c.inputStream
            val b = ByteArray(CHUNK)
            while (!released) {
                val n = input.read(b)
                if (n < 0) break
                val chunk = b.copyOf(n)
                while (!released && !queue.offer(chunk, 200, TimeUnit.MILLISECONDS)) {
                }
                queuedBytes.addAndGet(n)
            }
        } catch (_: Exception) {
        } finally {
            endOfStream = true
            fail()
        }
    }

    // ------------------------------------------------------------------ décodage

    private fun decode(known: AudioCodec?, prebuffer: Int) {
        var codec: MediaCodec? = null
        try {
            if (!waitFor(prebuffer)) return
            val splitter = FrameSplitter(known ?: detect() ?: return fail())
            var pts = 0L
            var playing = false
            val info = MediaCodec.BufferInfo()
            while (!released) {
                val chunk = queue.poll(200, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    if (endOfStream) return
                    // File vide : le réseau ne suit pas. On le dit, puis on attend de quoi repartir.
                    if (playing && queuedBytes.get() == 0) {
                        events.buffering()
                        if (!waitFor(prebuffer)) return
                        events.playing()
                    }
                    continue
                }
                queuedBytes.addAndGet(-chunk.size)
                splitter.feed(chunk)
                if (splitter.skipped > MAX_SKIPPED) return fail()
                while (!released) {
                    val frame = splitter.next() ?: break
                    val mc = codec ?: newCodec(frame).also { codec = it }
                    queueFrame(mc, frame, pts, info)
                    pts += frame.header.samplesPerFrame * 1_000_000L / frame.header.sampleRate
                    if (!playing && track != null) {
                        playing = true
                        events.playing()
                    }
                }
            }
        } catch (_: Exception) {
            fail()
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            track?.let { t ->
                track = null
                try { t.pause(); t.flush() } catch (_: Exception) {}
                t.release()
            }
        }
    }

    /** Attend [bytes] octets dans la file (ou la fin du flux) ; faux si le lecteur est fermé entre-temps. */
    private fun waitFor(bytes: Int): Boolean {
        while (!released && !endOfStream && queuedBytes.get() < bytes) Thread.sleep(50)
        return !released
    }

    /** Format inconnu du serveur et de l'annuaire : celui des premiers octets. */
    private fun detect(): AudioCodec? {
        val head = queue.toList().fold(ByteArray(0)) { a, b -> a + b }
        return AudioFrames.detect(head, head.size)
    }

    private fun newCodec(first: AudioFrame): MediaCodec {
        val h = first.header
        val format = if (h.codec == AudioCodec.MP3) {
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_MPEG, h.sampleRate, h.channels)
        } else {
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, h.sampleRate, h.channels).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(h.aacConfig()))
                setInteger(MediaFormat.KEY_IS_ADTS, 0)
            }
        }
        val mc = MediaCodec.createDecoderByType(if (h.codec == AudioCodec.MP3) MediaFormat.MIMETYPE_AUDIO_MPEG else MediaFormat.MIMETYPE_AUDIO_AAC)
        mc.configure(format, null, null, 0)
        mc.start()
        return mc
    }

    private fun queueFrame(mc: MediaCodec, frame: AudioFrame, pts: Long, info: MediaCodec.BufferInfo) {
        val len = frame.data.size - frame.payloadOffset
        while (!released) {
            val i = mc.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val buf = mc.getInputBuffer(i) ?: throw IOException("no input buffer")
                buf.clear()
                buf.put(frame.data, frame.payloadOffset, len)
                mc.queueInputBuffer(i, 0, len, pts, 0)
                drain(mc, info)
                return
            }
            drain(mc, info)
        }
    }

    private var pcm = ByteArray(16 * 1024)

    /** Le son décodé va à la piste ; elle est (re)créée à la fréquence et au nombre de canaux annoncés par le décodeur (l'AAC+ double la fréquence). */
    private fun drain(mc: MediaCodec, info: MediaCodec.BufferInfo) {
        while (!released) {
            val o = mc.dequeueOutputBuffer(info, 0)
            when {
                o >= 0 -> {
                    if (info.size > 0) {
                        val out = mc.getOutputBuffer(o) ?: throw IOException("no output buffer")
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        if (pcm.size < info.size) pcm = ByteArray(info.size)
                        out.get(pcm, 0, info.size)
                        val t = track ?: newTrack(mc.outputFormat)
                        t.write(pcm, 0, info.size)
                    }
                    mc.releaseOutputBuffer(o, false)
                }
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> newTrack(mc.outputFormat)
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                else -> {}
            }
        }
    }

    private var trackRate = 0
    private var trackChannels = 0

    private fun newTrack(f: MediaFormat): AudioTrack {
        val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        track?.let { t ->
            if (rate == trackRate && channels == trackChannels) return t
            track = null
            try { t.stop() } catch (_: Exception) {}
            t.release()
        }
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val size = maxOf(min * 2, rate * channels * 2 / 2)
        @Suppress("DEPRECATION")
        val t = AudioTrack(AudioManager.STREAM_MUSIC, rate, mask, AudioFormat.ENCODING_PCM_16BIT, size, AudioTrack.MODE_STREAM)
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            t.release()
            throw IOException("audio track not initialized ($rate Hz, $channels ch)")
        }
        @Suppress("DEPRECATION")
        t.setStereoVolume(gain, gain)
        t.play()
        trackRate = rate
        trackChannels = channels
        track = t
        return t
    }

    private companion object {
        const val CHUNK = 8 * 1024
        /** Jusqu'à 4 Mo d'avance dans la file : au-delà, la lecture du réseau attend. */
        const val QUEUE_CHUNKS = 512
        /** Avance à avoir avant de jouer, et après une coupure. */
        const val PREBUFFER_MS = 1500
        const val MIN_PREBUFFER = 8 * 1024
        const val MAX_PREBUFFER = 64 * 1024
        /** Autant d'octets sans trame lisible : ce n'est pas un flux MP3 ou AAC. */
        const val MAX_SKIPPED = 256 * 1024
        const val MAX_REDIRECTS = 5
        val RELEASER = Executors.newCachedThreadPool { r -> Thread(r, "toque-radio-fin").apply { isDaemon = true } }
    }
}
