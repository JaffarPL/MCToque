package app.toque.core

import app.toque.core.radio.AudioCodec
import app.toque.core.radio.AudioFrames
import app.toque.core.radio.FrameSplitter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AudioFramesTest {
    /** Trame MP3 MPEG 1 couche III, 128 kb/s, 44,1 kHz, stéréo : 417 octets (418 avec remplissage). */
    private fun mp3Frame(padding: Boolean = false, fill: Int = 0x11): ByteArray {
        val len = 144 * 128_000 / 44100 + (if (padding) 1 else 0)
        val f = ByteArray(len) { fill.toByte() }
        f[0] = 0xFF.toByte(); f[1] = 0xFB.toByte(); f[2] = (0x90 or (if (padding) 2 else 0)).toByte(); f[3] = 0x64
        return f
    }

    /** Trame ADTS AAC-LC (profil 1), 22 050 Hz (indice 7), mono, sans CRC, de [len] octets. */
    private fun adtsFrame(len: Int = 140, fill: Int = 0x22): ByteArray {
        val f = ByteArray(len) { fill.toByte() }
        f[0] = 0xFF.toByte(); f[1] = 0xF1.toByte()
        f[2] = ((1 shl 6) or (7 shl 2) or 0).toByte()
        f[3] = ((1 shl 6) or ((len shr 11) and 3)).toByte()
        f[4] = ((len shr 3) and 0xFF).toByte()
        f[5] = (((len and 7) shl 5) or 0x1F).toByte()
        f[6] = 0xFC.toByte()
        return f
    }

    @Test fun readsAnMp3Header() {
        val h = AudioFrames.mp3(mp3Frame(), 0, 4)!!
        assertEquals(AudioCodec.MP3, h.codec)
        assertEquals(417, h.length)
        assertEquals(44100, h.sampleRate)
        assertEquals(2, h.channels)
        assertEquals(1152, h.samplesPerFrame)
        assertEquals(418, AudioFrames.mp3(mp3Frame(padding = true), 0, 4)!!.length)
    }

    @Test fun readsAnAdtsHeaderAndItsDecoderConfig() {
        val h = AudioFrames.adts(adtsFrame(140), 0, 7)!!
        assertEquals(AudioCodec.AAC, h.codec)
        assertEquals(140, h.length)
        assertEquals(7, h.headerLength)
        assertEquals(22050, h.sampleRate)
        assertEquals(1, h.channels)
        // RMF FM (AAC+ 48 kb/s) : le lecteur du robot donne lui aussi 0x13 0x88.
        assertArrayEquals(byteArrayOf(0x13, 0x88.toByte()), h.aacConfig())
    }

    @Test fun rejectsWhatIsNotAHeader() {
        assertNull(AudioFrames.mp3(ByteArray(8), 0, 8))
        assertNull(AudioFrames.adts(mp3Frame(), 0, 9))
        // Couche II : pas pour le décodeur MP3.
        val layer2 = mp3Frame().also { it[1] = 0xFD.toByte() }
        assertNull(AudioFrames.mp3(layer2, 0, 4))
    }

    @Test fun contentTypes() {
        assertEquals(AudioCodec.MP3, AudioFrames.codecFor("audio/mpeg"))
        assertEquals(AudioCodec.AAC, AudioFrames.codecFor("audio/aacp; charset=x"))
        assertNull(AudioFrames.codecFor("application/vnd.apple.mpegurl"))
        assertEquals(AudioCodec.AAC, AudioFrames.codecForName("AAC+"))
    }

    @Test fun locksOnAStreamThatStartsMidFrame() {
        val s = FrameSplitter(AudioCodec.MP3)
        // Fin d'une trame (avec un faux 0xFF 0xFB au milieu), puis trois trames.
        val junk = ByteArray(150) { 0x33 }.also { it[40] = 0xFF.toByte(); it[41] = 0xFB.toByte(); it[42] = 0x90.toByte() }
        s.feed(junk + mp3Frame() + mp3Frame(padding = true) + mp3Frame())
        val lengths = generateSequence { s.next() }.map { it.data.size }.toList()
        // Le faux en-tête est écarté ; une fois calé, une trame entière suffit (la dernière n'attend pas la suivante).
        assertEquals(listOf(417, 418, 417), lengths)
    }

    @Test fun waitsForMissingBytesAndResyncsAfterAGap() {
        val s = FrameSplitter(AudioCodec.AAC)
        val stream = adtsFrame(140) + adtsFrame(150) + adtsFrame(140)
        s.feed(stream, 0, 100)
        assertNull(s.next())
        s.feed(stream, 100, stream.size - 100)
        assertEquals(140, s.next()!!.data.size)
        assertEquals(150, s.next()!!.data.size)
        assertEquals(140, s.next()!!.data.size)
        assertNull(s.next())
        // Octets perdus : le découpage se recale sur les trames suivantes.
        s.feed(ByteArray(37) { 0x44 } + adtsFrame(160) + adtsFrame(160))
        val f = s.next()
        assertNotNull(f)
        assertEquals(160, f!!.data.size)
        assertEquals(7, f.payloadOffset)
    }

    @Test fun detectsTheFormat() {
        val mp3 = ByteArray(10) + mp3Frame() + mp3Frame()
        assertEquals(AudioCodec.MP3, AudioFrames.detect(mp3, mp3.size))
        val aac = ByteArray(10) + adtsFrame() + adtsFrame()
        assertEquals(AudioCodec.AAC, AudioFrames.detect(aac, aac.size))
        assertNull(AudioFrames.detect(ByteArray(2000) { 7 }, 2000))
    }
}
