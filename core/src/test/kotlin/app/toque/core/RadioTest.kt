package app.toque.core

import app.toque.core.radio.IcyTitle
import app.toque.core.radio.RadioStation
import app.toque.core.radio.RadioStations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class RadioTest {
    @Test fun directoryAnswer() {
        val s = RadioStations.parse("""[
            {"stationuuid":"a","name":"  Radio   Jeden ","url":"http://x/list.m3u","url_resolved":"http://x/live","codec":"MP3","bitrate":128,"tags":"news,talk,,polska,extra","hls":0},
            {"stationuuid":"b","name":"Same address","url":"http://x/live","url_resolved":"http://x/live","codec":"MP3","bitrate":128,"tags":"","hls":0},
            {"stationuuid":"c","name":"No resolved","url":"https://y/aac","url_resolved":"","codec":"AAC+","bitrate":0,"tags":"","hls":0},
            {"stationuuid":"d","name":"Playlist","url":"https://z/a.m3u8","url_resolved":"https://z/a.m3u8","codec":"UNKNOWN","bitrate":0,"tags":"","hls":1},
            {"stationuuid":"e","name":"Unreadable","url":"https://z/f","url_resolved":"https://z/f","codec":"FLV","bitrate":0,"tags":"","hls":0},
            {"stationuuid":"f","name":"Not http","url":"mms://z/f","url_resolved":"","codec":"MP3","bitrate":0,"tags":"","hls":0}
        ]""")
        assertEquals(listOf("a", "c", "d"), s.map { it.id })
        assertEquals("Radio Jeden", s[0].name)
        assertEquals("http://x/live", s[0].url)
        assertEquals("MP3 · 128 kb/s · news, talk, polska", s[0].details)
        assertEquals("https://y/aac", s[1].url)
        assertEquals("", s[2].details)
    }

    @Test fun keptStations() {
        val s = listOf(RadioStation("1", "Trójka « é »", "https://x/3", "MP3", 192, "rock"))
        assertEquals(s, RadioStations.decode(RadioStations.encode(s)))
        assertTrue(RadioStations.decode("").isEmpty())
        assertTrue(RadioStations.decode("[{").isEmpty())
    }

    @Test fun requests() {
        assertTrue(RadioStations.searchPath(" ", "PL").startsWith("/json/stations/search?countrycode=PL&hidebroken=true"))
        assertTrue(RadioStations.searchPath("złote przeboje", "PL").startsWith("/json/stations/search?name=z%C5%82ote+przeboje&hidebroken"))
        assertEquals("PL", RadioStations.country("Europe/Warsaw", "en"))
        assertEquals("PT", RadioStations.country("Asia/Tokyo", "pt-PT"))
        assertEquals("", RadioStations.country("Asia/Tokyo", "en"))
    }

    private fun stream(meta: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(10_000) { 7 })
        val blocks = (meta.size + 15) / 16
        out.write(blocks)
        out.write(meta.copyOf(blocks * 16))
        return out.toByteArray()
    }

    @Test fun songTitle() {
        assertEquals("Maanam - Kocham cię, kochanie moje",
            IcyTitle.read(stream("StreamTitle='Maanam - Kocham cię, kochanie moje';StreamUrl='';".toByteArray()).inputStream(), 10_000))
        assertEquals("Guns N' Roses - Don't Cry", IcyTitle.read(stream("StreamTitle='Guns N' Roses - Don't Cry';".toByteArray()).inputStream(), 10_000))
        assertEquals("Café", IcyTitle.read(stream("StreamTitle='Café';".toByteArray(Charsets.ISO_8859_1)).inputStream(), 10_000))
        assertEquals("", IcyTitle.read(stream(ByteArray(0)).inputStream(), 10_000))
        assertEquals("", IcyTitle.parse("StreamTitle=' - ';"))
    }
}
