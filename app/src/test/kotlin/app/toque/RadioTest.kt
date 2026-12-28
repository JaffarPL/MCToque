package app.toque

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.toque.core.i18n.I18n
import app.toque.core.machine.LinkState
import app.toque.core.machine.Snapshot
import app.toque.core.radio.RadioStation
import app.toque.machine.MachineService
import app.toque.radio.Radio
import app.toque.radio.StreamPlayer
import app.toque.ui.MainActivity
import app.toque.ui.Sounds
import app.toque.ui.TopBar
import app.toque.ui.Ui
import app.toque.ui.screens.HomeScreen
import app.toque.ui.screens.RadioScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.time.Duration

/** Radio Internet sur l'écran du robot (1024×600) : choix d'une station, barre du haut, coupures. Rien ne passe par le réseau. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w1024dp-h600dp-land-mdpi", application = ScreenshotApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RadioTest {
    private val outDir = File(System.getProperty("toque.screenshots") ?: "build/screenshots").apply { mkdirs() }
    private lateinit var activity: MainActivity
    private lateinit var app: ScreenshotApp
    private var activityController: ActivityController<MainActivity>? = null
    private var serviceController: ServiceController<MachineService>? = null

    private class FakePlayer(val url: String, var level: Float, val events: StreamPlayer.Events) : StreamPlayer {
        var released = false
        override fun setVolume(v: Float) { level = v }
        override fun release() { released = true }
    }
    private val players = ArrayList<FakePlayer>()
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private var online = true

    @After fun tearDown() {
        I18n.select("fr")
        try { activityController?.pause()?.stop()?.destroy() } catch (_: Throwable) {}
        try { serviceController?.destroy() } catch (_: Throwable) {}
        idle()
    }

    private fun idle() = repeat(3) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(20)
    }

    private fun later(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!cond()) {
            assertTrue("attente trop longue : $what", System.currentTimeMillis() < end)
            idle()
        }
    }

    private fun start(): Radio {
        app = org.robolectric.RuntimeEnvironment.getApplication() as ScreenshotApp
        app.radio.newPlayer = { url, volume, events -> FakePlayer(url, volume, events).also { players += it } }
        app.radio.fetch = { url ->
            asked += url
            if (!online) throw IOException("hors ligne")
            """[{"stationuuid":"1","name":"Polskie Radio Program III Trójka","url_resolved":"http://127.0.0.1:1/3","codec":"MP3","bitrate":192,"tags":"rock,news"},
                {"stationuuid":"2","name":"RMF FM","url_resolved":"http://127.0.0.1:1/rmf","codec":"AAC","bitrate":48,"tags":"pop"},
                {"stationuuid":"3","name":"Radio 357","url_resolved":"http://127.0.0.1:1/357","codec":"MP3","bitrate":128,"tags":"pop,rock"}]"""
        }
        val service = Robolectric.buildService(MachineService::class.java).create().also { serviceController = it }.get()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, MachineService::class.java),
            service.onBind(Intent(app, MachineService::class.java)))
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().also { activityController = it }.get()
        waitFor("base simulée prête") { app.machine.snapshot.ready }
        return app.radio
    }

    private fun views(v: View = activity.window.decorView, out: MutableList<View> = ArrayList()): List<View> {
        if (v.visibility != View.VISIBLE) return out
        out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) views(v.getChildAt(i), out)
        return out
    }

    private fun text(t: String) = views().firstOrNull { it is TextView && it.text.toString() == t }
    private fun described(d: String) = views().filter { it.contentDescription?.toString() == d }

    private fun tap(v: View) {
        var x = v
        while (!x.isClickable) x = x.parent as View
        x.performClick()
        idle()
    }

    private fun shot(name: String) {
        idle()
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1024, 600)
        val bmp = Bitmap.createBitmap(1024, 600, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun pickAStationThenPauseItFromTheTopBar() {
        val radio = start()
        assertTrue(activity.current is HomeScreen)
        assertTrue("pas de lecture sans station choisie", described("Écouter la radio").isEmpty())
        shot("60-accueil-radio")
        tap(described("Radio").single { it is TextView })
        assertTrue(activity.current is RadioScreen)
        waitFor("liste des stations") { text("RMF FM") != null }
        assertTrue(asked.first().contains("/json/stations/search?countrycode="))
        shot("61-radio-choix")

        tap(text("RMF FM")!!)
        assertEquals("http://127.0.0.1:1/rmf", players.single().url)
        assertEquals(Radio.State.CONNECTING, radio.state)
        players.single().events.playing()
        idle()
        assertEquals(Radio.State.PLAYING, radio.state)
        tap(described("Ajouter aux favoris").first())
        assertEquals(listOf("1"), radio.favorites.map { it.id })
        assertNotNull(text("Favoris"))
        shot("62-radio-joue")

        // De retour à l'accueil, la radio continue ; le bouton de la barre la coupe et la relance.
        activity.home()
        idle()
        assertFalse(players.single().released)
        assertNotNull("nom de la station dans la barre", text("RMF FM"))
        shot("63-accueil-radio-joue")
        tap(described("Mettre la radio en pause").single())
        assertTrue(players.single().released)
        assertEquals(Radio.State.STOPPED, radio.state)
        assertNotNull("en pause, le nom reste", text("RMF FM"))
        shot("63b-accueil-radio-pause")
        tap(described("Écouter la radio").single())
        assertEquals(2, players.size)
        // Gardés pour le prochain démarrage.
        assertEquals("2", Radio(app).station!!.id)
        assertEquals(listOf("1"), Radio(app).favorites.map { it.id })
    }

    @Test fun aLostStreamIsRetriedThenGivenUp() {
        val radio = start()
        radio.play(RadioStation("9", "Radio X", "http://127.0.0.1:1/x"))
        players[0].events.playing()
        idle()
        players[0].events.lost()
        idle()
        assertTrue(players[0].released)
        // Un évènement tardif du lecteur fermé ne compte plus.
        players[0].events.playing()
        idle()
        assertEquals(Radio.State.CONNECTING, radio.state)
        for ((i, wait) in Radio.RETRY_MS.withIndex()) {
            later(wait)
            assertEquals(i + 2, players.size)
            if (i < Radio.RETRY_MS.size - 1) players.last().events.lost() else later(Radio.CONNECT_MS)
            idle()
        }
        assertEquals(Radio.State.STOPPED, radio.state)
        assertNotNull(text("Radio X ne répond pas"))
        assertTrue(players.all { it.released })
    }

    @Test fun theRadioGoesQuietUnderAnAlarmAndStopsWithTheScreen() {
        val radio = start()
        radio.play(RadioStation("9", "Radio X", "http://127.0.0.1:1/x"))
        val loud = players[0].level
        Sounds.onSound!!.invoke(1_000)
        idle()
        assertTrue(players[0].level < loud / 2)
        later(1_400)
        assertEquals(loud, players[0].level, 0.001f)
        activityController!!.pause().stop()
        assertEquals(Radio.State.STOPPED, radio.state)
        activityController!!.start().resume()
    }

    /** Les écrans de la radio en polonais (mots plus longs, pastille de la démo comprise). */
    @Test fun polishScreens() {
        start()
        app.prefs.language = "pl"
        I18n.select("pl")
        activityController!!.recreate()
        activity = activityController!!.get()
        activity.openRadio()
        waitFor("liste des stations") { text("RMF FM") != null }
        tap(text("RMF FM")!!)
        players.last().events.playing()
        tap(described("Dodaj do ulubionych").first())
        assertNotNull(text("Najczęściej słuchane"))
        shot("66-radio-pl")
        activity.home()
        shot("67-accueil-radio-pl")
        tap(described("Wstrzymaj radio").single())
        shot("68-accueil-radio-pause-pl")
    }

    @Test fun noDirectory() {
        online = false
        start()
        activity.openRadio()
        waitFor("message") { text("Réessayer") != null }
        shot("64-radio-hors-ligne")
        online = true
        tap(text("Réessayer")!!)
        waitFor("liste des stations") { text("RMF FM") != null }
    }

    /** Quelles que soient les alertes et la langue, Retour et Accueil restent dans l'écran de 1024 px. */
    @Test fun homeButtonStaysOnTheBar() {
        val radio = start()
        radio.play(RadioStation("9", "Polskie Radio Program III Trójka", "http://127.0.0.1:1/x"))
        players[0].events.playing()
        idle()
        val quiet = Snapshot(link = LinkState.READY, hasSample = true, actualTempC = 22)
        val states = listOf("robot" to quiet, "calme" to quiet, "couvercle" to quiet.copy(lidOpen = true, actualTempC = 100),
            "liaison" to quiet.copy(link = LinkState.LOST, lidOpen = true, actualTempC = 100))
        for (lang in listOf("fr", "pl", "de")) {
            I18n.select(lang)
            for ((name, s) in states) {
                // « robot » : la vraie machine, dont la pastille de liaison n'a que son icône quand tout va bien.
                app.prefs.mode = if (name == "robot") Prefs.Mode.HARDWARE else Prefs.Mode.DEMO
                val bar = TopBar(activity)
                bar.setTitle("Velouté de potimarron aux châtaignes", canGoBack = true)
                bar.showRadio(radio)
                bar.update(s)
                bar.startClock()
                bar.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(TopBar.HEIGHT, View.MeasureSpec.EXACTLY))
                bar.layout(0, 0, 1024, TopBar.HEIGHT)
                val bmp = Bitmap.createBitmap(1024, TopBar.HEIGHT, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                canvas.drawColor(Ui.BG)
                bar.draw(canvas)
                File(outDir, "65-barre-radio-$lang-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                if (name == "robot") assertTrue("$lang : nom de la station absent",
                    views(bar).any { it is TextView && it.text.startsWith("Polskie Radio") })
                val home = bar.getChildAt(bar.childCount - 1)
                assertTrue("$lang $name : Accueil finit à ${home.right}", home.right <= 1024 - bar.paddingRight && home.width == TopBar.TOUCH)
                assertTrue("$lang $name : Retour n'a plus sa place", bar.getChildAt(0).width >= TopBar.TOUCH)
                bar.stopClock()
            }
        }
    }
}
