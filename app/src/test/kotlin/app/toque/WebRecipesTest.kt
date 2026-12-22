package app.toque

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.toque.core.web.AniaGotuje
import app.toque.core.web.KwestiaSmaku
import app.toque.core.web.WebHit
import app.toque.recipes.WebRecipes
import app.toque.ui.screens.WebRecipeScreen
import app.toque.ui.screens.WebRecipesScreen
import app.toque.core.i18n.I18n
import app.toque.machine.MachineService
import app.toque.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Recettes du web : recherche dans les deux sites, lecture d'une recette, site en panne, molette. */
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
        WebRecipes.forget()
        if (activityController == null) return // essai ignoré : rien n'a démarré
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

    private fun screenshot(name: String) {
        val bmp = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Pages demandées aux sites, dans l'ordre. */
    private val asked: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    /** Deux petits sites factices, à la structure des vrais (voir RecipeSitesTest, dans core). */
    private fun fakeSites(kwestiaDown: Boolean = false) {
        WebRecipes.forget()
        WebRecipes.fetchImage = { throw java.io.IOException("pas de photo") }
        WebRecipes.fetchPage = { url ->
            asked += url
            when {
                kwestiaDown && "kwestiasmaku" in url -> throw java.io.IOException("hors ligne")
                "kwestiasmaku.com/szukaj" in url -> "<h1>Wyniki wyszukiwania</h1>" + (1..2).joinToString("") {
                    "<div class='node node-przepis node-teaser'><div class='field-name-title'><a href='/przepis/k$it'>Zupa K$it</a></div></div>" }
                "aniagotuje.pl/szukaj" in url -> "<article><a href='/przepis/a1'><h2>Zupa A1</h2></a></article>"
                "/przepis/a1" in url -> "<h1>Zupa A1</h1><section class='post-ingredients-group'><ul><li><span itemprop='recipeIngredient'>woda</span></li></ul></section>" +
                    "<div itemprop='recipeInstructions'><div class='step-name'>Krok 1: Gotuj</div><div class='step-text'><p>Zagotuj wodę.</p></div></div>"
                else -> "<h1>Przerwa</h1>"
            }
        }
    }

    private fun openSearch() {
        start()
        click("Recettes\ndu web")
        assertTrue(activity.current is WebRecipesScreen)
    }

    @Test fun oneSearchCoversBothSitesAndOpensTheRecipe() {
        fakeSites()
        openSearch()
        screenshot("web-home-fr")
        assertTrue("rien n'est demandé avant une recherche", asked.isEmpty())
        click("zupa")
        waitFor("résultats") { seen("Zupa K1").isNotEmpty() }
        assertEquals(1, seen("Zupa A1").size)
        assertEquals("une page par site", 2, asked.size)
        activity.push(WebRecipeScreen(activity, WebHit(AniaGotuje, "https://aniagotuje.pl/przepis/a1", "Zupa A1", "", "")))
        waitFor("recette") { seen("Zagotuj wodę.").isNotEmpty() }
        assertEquals(1, seen("woda").size)
        activity.back()
        idle(2)
        assertEquals("les résultats sont toujours là", 1, seen("Zupa K2").size)
    }

    @Test fun oneSiteOnly() {
        fakeSites()
        openSearch()
        click("Ania gotuje")
        click("zupa")
        waitFor("résultats") { seen("Zupa A1").isNotEmpty() }
        assertTrue(asked.all { "aniagotuje.pl" in it })
        assertTrue(seen("Zupa K1").isEmpty())
    }

    @Test fun aSiteDownIsSaidAndTheOtherStillAnswers() {
        fakeSites(kwestiaDown = true)
        openSearch()
        click("zupa")
        waitFor("résultats") { seen("Zupa A1").isNotEmpty() }
        assertEquals(1, seen("Kwestia smaku ne répond pas. Vérifiez le Wi-Fi du robot.").size)
        activity.push(WebRecipeScreen(activity, WebHit(KwestiaSmaku, "https://www.kwestiasmaku.com/przepis/k1", "Zupa K1", "", "")))
        waitFor("message") { seen("Réessayer").isNotEmpty() }
    }

    @Test fun theKnobPicksAnIdeaThenARecipe() {
        fakeSites()
        openSearch()
        val screen = activity.current!!
        screen.onKnob(1)
        screen.onKnobPress()
        waitFor("résultats") { seen("Zupa K1").isNotEmpty() }
        idle(2)
        screen.onKnob(1)
        screen.onKnobPress()
        idle(2)
        assertTrue(activity.current is WebRecipeScreen)
        assertEquals("Zupa K1", activity.current!!.title)
    }

    /** Vraies pages déjà enregistrées, pour les captures : -Dtoque.webPages=<dossier>. Sinon ignoré. */
    @Test fun screenshotsWithSavedPages() {
        val dir = System.getProperty("toque.webPages")
        org.junit.Assume.assumeTrue(dir != null)
        fun saved(url: String) = File(dir, java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) })
        fun read(url: String): ByteArray {
            val f = saved(url)
            if (!f.exists()) { File(dir, "missing.txt").appendText(url + "\n"); throw java.io.IOException("absent") }
            return f.readBytes()
        }
        WebRecipes.forget()
        WebRecipes.fetchPage = { String(read(it), Charsets.UTF_8) }
        WebRecipes.fetchImage = { read(it) }
        app.prefs.language = "pl"
        I18n.select("pl")
        start()
        screenshot("web-1-home")
        click("Przepisy\nz sieci")
        screenshot("web-2-search")
        click("pierogi")
        waitFor("résultats") { seen("Pierogi ruskie").isNotEmpty() }
        repeat(60) { idle() }
        screenshot("web-3-results")
        for ((n, hit) in listOf(
            "4-kwestia" to WebHit(KwestiaSmaku, "https://www.kwestiasmaku.com/kuchnia_polska/pierogi/pierogi_ruskie/przepis.html", "Pierogi ruskie", "", ""),
            "6-ania" to WebHit(AniaGotuje, "https://aniagotuje.pl/przepis/ryba-po-grecku", "Ryba po grecku", "", ""))) {
            activity.push(WebRecipeScreen(activity, hit))
            waitFor("recette") { seen("Składniki").isNotEmpty() }
            repeat(40) { idle() }
            screenshot("web-$n")
            activity.current!!.onKnob(4)
            activity.current!!.onKnobPress()
            activity.current!!.onKnob(3)
            pass(1_000)
            screenshot("web-$n-scrolled")
            activity.back()
        }
    }
}
