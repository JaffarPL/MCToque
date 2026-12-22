package app.toque

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.webkit.WebView
import app.toque.ui.screens.HomeScreen
import app.toque.ui.screens.WebRecipeScreen
import app.toque.ui.screens.WebRecipesScreen
import app.toque.core.i18n.I18n
import app.toque.machine.MachineService
import app.toque.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Recettes du web : menu des sites, lecture d'un site, retour, liens qui en sortent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w1024dp-h600dp-land-mdpi", application = ScreenshotApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebRecipesTest {
    private val outDir = File(System.getProperty("toque.screenshots") ?: "build/screenshots").apply { mkdirs() }
    private lateinit var activity: MainActivity
    private var activityController: ActivityController<MainActivity>? = null
    private var serviceController: ServiceController<MachineService>? = null

    private val app get() = RuntimeEnvironment.getApplication() as ScreenshotApp

    @After fun tearDown() {
        try { app.machine.stop() } catch (_: Throwable) {}
        try { activityController?.pause()?.stop()?.destroy() } catch (_: Throwable) {}
        try { serviceController?.destroy() } catch (_: Throwable) {}
        idle(2)
        I18n.select("fr")
    }

    private fun idle(rounds: Int = 1) {
        repeat(rounds) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Le temps passe (horloge des essais) : la veille le compte. */
    private fun pass(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        idle()
    }

    private fun waitFor(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            assertTrue("attente trop longue : $what", System.currentTimeMillis() < end)
            idle()
            Thread.sleep(30)
        }
    }

    private fun start() {
        val service = Robolectric.buildService(MachineService::class.java).create().also { serviceController = it }.get()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, MachineService::class.java),
            service.onBind(Intent(app, MachineService::class.java)))
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().also { activityController = it }.get()
        waitFor("base simulée prête") { app.machine.snapshot.ready }
        pass(1_000)
    }

    private val decor: View get() = activity.window.decorView

    private fun texts(v: View, out: MutableList<TextView> = ArrayList()): List<TextView> {
        if (v is TextView) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        return out
    }

    private fun shown(v: View): Boolean {
        var x: View? = v
        while (x != null) {
            if (x.visibility != View.VISIBLE) return false
            x = x.parent as? View
        }
        return true
    }

    private fun seen(text: String, root: View = decor) = texts(root).filter { it.text.toString() == text && shown(it) }

    private fun click(text: String, root: View = decor) {
        var v: View = seen(text, root).single()
        while (!v.isClickable) v = v.parent as View
        v.performClick()
        idle(2)
    }

    private fun webView(v: View = decor): WebView? {
        if (v is WebView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) webView(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun screenshot(name: String) {
        val bmp = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun homeTileOpensTheMenuThenTheSite() {
        start()
        screenshot("web-home-fr")
        click("Recettes\ndu web")
        click("Ania gotuje")
        assertTrue(activity.current is WebRecipeScreen)
        assertEquals("https://aniagotuje.pl/", shadowOf(webView()!!).lastLoadedUrl)
    }

    @Test fun polishScreens() {
        app.prefs.language = "pl"
        I18n.select("pl")
        start()
        screenshot("web-home-pl")
        click("Przepisy\nz sieci")
        screenshot("web-menu-pl")
        for (site in listOf("Kwestia smaku", "Ania gotuje")) {
            click(site)
            screenshot("web-frame-" + site.substringBefore(' ').lowercase())
            activity.back()
            idle(2)
        }
    }

    @Test fun backGoesThroughThePagesBeforeLeaving() {
        start()
        click("Recettes\ndu web")
        click("Kwestia smaku")
        val web = webView()!!
        shadowOf(web).pushEntryToHistory("https://www.kwestiasmaku.com/")
        shadowOf(web).pushEntryToHistory("https://www.kwestiasmaku.com/przepis/a")
        activity.back()
        idle()
        assertTrue(activity.current is WebRecipeScreen)
        activity.back()
        idle(2)
        assertTrue(activity.current is WebRecipesScreen)
        assertTrue("moteur du navigateur libéré", shadowOf(web).wasDestroyCalled())
        activity.back()
        assertTrue(activity.current is HomeScreen)
    }

    @Test fun homeLeavesTheSiteAtOnce() {
        start()
        click("Recettes\ndu web")
        click("Kwestia smaku")
        val web = webView()!!
        shadowOf(web).pushEntryToHistory("https://www.kwestiasmaku.com/")
        shadowOf(web).pushEntryToHistory("https://www.kwestiasmaku.com/przepis/a")
        activity.home()
        idle(2)
        assertTrue(activity.current is HomeScreen)
        assertTrue(shadowOf(web).wasDestroyCalled())
    }

    @Test fun linksOutOfTheSiteDoNotOpen() {
        start()
        activity.push(WebRecipesScreen(activity))
        idle()
        click("Kwestia smaku")
        val web = webView()!!
        val client = shadowOf(web).webViewClient
        @Suppress("DEPRECATION")
        fun blocked(url: String) = client.shouldOverrideUrlLoading(web, url)
        assertFalse(blocked("https://www.kwestiasmaku.com/przepis/a"))
        assertTrue(blocked("https://example.com/"))
        assertTrue(blocked("intent://scan/#Intent;end"))
    }
}
