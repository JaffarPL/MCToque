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
import app.toque.core.web.CentrumRespo
import app.toque.core.web.DoradcaSmaku
import app.toque.core.web.KwestiaSmaku
import app.toque.core.web.Przepisownia
import app.toque.core.web.RecipeSites
import app.toque.core.web.TyGotujesz
import app.toque.core.web.WebHit
import app.toque.core.web.Zmiksowane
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
                else -> nothing(url) ?: "<h1>Przerwa</h1>"
            }
        }
    }

    /** Page « rien trouvé » des autres sites. */
    private fun nothing(url: String): String? = when {
        "doradcasmaku.pl/przepisy-polecane" in url -> "<div class='recipes-search-list-page'>Nie znaleźliśmy przepisów</div>"
        "przepisownia.pl/wyszukaj" in url -> "<input id='recipe-auto-suggestions'>"
        "centrumrespo.pl/przepisy/?s=" in url -> "<div class='recipes__wrapper'></div>"
        "zmiksowane.com/wyszukiwarka" in url -> "<p>Nie znaleziono przepisów</p>"
        "tygotujesz.pl/przepisy#" in url -> "<a href='/przepisy/bigos'>Bigos</a>"
        else -> null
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
        assertEquals("une page par site", RecipeSites.ALL.size, asked.size)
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
        assertEquals(1, seen("Pas de réponse : Kwestia smaku. Vérifiez le Wi-Fi du robot.").size)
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

    /** Fait glisser le doigt de [from] à [to], comme sur l'écran : l'évènement part de la fenêtre. */
    private fun drag(x: Float, from: Float, to: Float) {
        val t0 = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, y: Float, at: Long) =
            android.view.MotionEvent.obtain(t0, t0 + at, action, x, y, 0).let { activity.dispatchTouchEvent(it); it.recycle() }
        send(android.view.MotionEvent.ACTION_DOWN, from, 0)
        for (i in 1..10) send(android.view.MotionEvent.ACTION_MOVE, from + (to - from) * i / 10, i * 16L)
        send(android.view.MotionEvent.ACTION_UP, to, 176)
        settle()
    }

    /** Laisse finir un défilement animé : il n'avance que quand la page est dessinée, ce que l'essai fait image par image. */
    private fun settle() {
        val canvas = Canvas(Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888))
        repeat(30) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
            decor.draw(canvas)
        }
        idle()
    }

    /** Un cran ou l'appui de la molette, comme touche reçue par l'activité. */
    private fun key(code: Int) {
        activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        settle()
    }

    private fun <T : View> find(type: Class<T>, v: View = decor, out: MutableList<T> = ArrayList()): List<T> {
        if (type.isInstance(v) && shown(v)) out += type.cast(v)!!
        if (v is ViewGroup) for (i in 0 until v.childCount) find(type, v.getChildAt(i), out)
        return out
    }

    private fun grid() = find(android.widget.GridView::class.java).single()

    @Test fun theRecipePhotoOpensOnTheWholeScreen() {
        fakeSites()
        val png = java.io.ByteArrayOutputStream().also {
            Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        WebRecipes.fetchImage = { png }
        WebRecipes.fetchPage = { "<h1>Zupa</h1><div class='article-main-img'><img src='/zupa.png'></div><section class='post-ingredients-group'><ul>" +
            "<li><span itemprop='recipeIngredient'>woda</span></li></ul></section><div itemprop='recipeInstructions'><div class='step-text'><p>Gotuj.</p></div></div>" }
        start()
        activity.push(WebRecipeScreen(activity, WebHit(AniaGotuje, "https://aniagotuje.pl/przepis/a1", "Zupa", "", "")))
        fun photos() = find(android.widget.ImageView::class.java).filter { it.tag == "https://aniagotuje.pl/zupa.png" || (it.tag as? String)?.contains("web-recipes") == true }
        waitFor("photo") { photos().singleOrNull()?.drawable != null }
        val closings = listOf<() -> Unit>({ photos().last().performClick() }, { key(android.view.KeyEvent.KEYCODE_ENTER) }, { activity.onBackPressed() })
        for (close in closings) {
            photos().single().performClick()
            waitFor("photo en grand") { photos().size == 2 && photos().last().drawable != null }
            settle()
            val big = photos().last()
            assertEquals(decor.width to decor.height, big.width to big.height)
            close()
            settle()
            assertTrue("refermée", !activity.overlayShown)
            assertTrue("toujours sur la recette", activity.current is WebRecipeScreen)
        }
    }

    @Test fun aSlowSiteDoesNotHoldTheOthersBack() {
        fakeSites()
        val quick = WebRecipes.fetchPage
        val gate = java.util.concurrent.CountDownLatch(1)
        WebRecipes.fetchPage = { url -> if ("kwestiasmaku" in url) gate.await(); quick(url) }
        openSearch()
        click("zupa")
        waitFor("autres sites lus") { asked.size == RecipeSites.ALL.size - 1 }
        pass(3_000)
        assertEquals(1, seen("Zupa A1").size)
        gate.countDown()
        waitFor("site lent") { seen("Zupa K1").isNotEmpty() }
        assertEquals("à la suite, sans rien déplacer", "Zupa A1", (grid().adapter.getItem(0) as WebHit).title)
    }

    @Test fun fingerAndKnobScrollTheResultsAndTheRecipe() {
        fakeSites()
        val ingredients = (1..60).joinToString("") { "<li><span itemprop='recipeIngredient'>składnik $it</span></li>" }
        WebRecipes.fetchPage = { url ->
            asked += url
            when {
                "aniagotuje" !in url -> nothing(url) ?: throw java.io.IOException("hors ligne")
                "/szukaj" in url -> {
                    val page = Regex("strona/(\\d+)").find(url)?.groupValues?.get(1)?.toInt() ?: 1
                    (1..12).joinToString("") { "<article><a href='/przepis/p$page-$it'><h2>Zupa $page-$it</h2></a><a href='/przepis/p$page-$it#vote'>4.8</a></article>" } +
                        if (page < 3) "<a href='/szukaj/strona/${page + 1}?s=zupa'>dalej</a>" else ""
                }
                else -> "<h1>Zupa</h1><section class='post-ingredients-group'><ul>$ingredients</ul></section><div itemprop='recipeInstructions'>" +
                    "<div class='step-text'>" + "<p>Zagotuj wodę i mieszaj.</p>".repeat(60) + "</div></div><script>x={votes:12,score:4.5}</script>"
            }
        }
        openSearch()
        click("zupa")
        waitFor("résultats") { seen("Zupa 1-1").isNotEmpty() }
        pass(500)
        val grid = grid()
        assertEquals(0, grid.firstVisiblePosition)
        assertTrue("note dans la liste", seen("4,8").isNotEmpty())
        repeat(3) { drag(500f, 520f, 220f) }
        assertTrue("le doigt fait défiler les résultats", grid.firstVisiblePosition > 0)
        // Robolectric garde l'écouteur de défilement de la grille sans l'appeler : l'essai le fait à sa place.
        shadowOf(grid).onScrollListener.onScroll(grid, grid.firstVisiblePosition, grid.childCount, grid.adapter.count)
        waitFor("page suivante") { grid.adapter.count == 24 }
        val before = grid.firstVisiblePosition
        repeat(14) { key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertTrue("la molette fait défiler les résultats", grid.firstVisiblePosition > before)

        key(android.view.KeyEvent.KEYCODE_ENTER)
        waitFor("recette") { seen("składnik 1").isNotEmpty() }
        pass(500)
        assertEquals("note au-dessus des ingrédients", 1, seen("4,5/5 · 12 notes").size)
        val (left, right) = find(android.widget.ScrollView::class.java)
        drag(200f, 500f, 200f)
        assertTrue("doigt, ingrédients", left.scrollY > 0)
        assertEquals(0, right.scrollY)
        drag(700f, 500f, 200f)
        assertTrue("doigt, préparation", right.scrollY > 0)
        val l = left.scrollY
        val r = right.scrollY
        key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("molette, préparation", right.scrollY > r)
        assertEquals(l, left.scrollY)
        key(android.view.KeyEvent.KEYCODE_ENTER)
        key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("molette, ingrédients", left.scrollY > l)
        repeat(15) { drag(200f, 500f, 120f) }
        assertTrue("jusqu'au dernier ingrédient", left.scrollY + left.height >= left.getChildAt(0).height)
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
        repeat(7) { activity.current!!.onKnob(-1) }
        settle()
        screenshot("web-3-filters")
        grid().setSelection(8)
        repeat(60) { idle() }
        screenshot("web-3-more")
        for ((n, hit) in listOf(
            "4-kwestia" to WebHit(KwestiaSmaku, "https://www.kwestiasmaku.com/kuchnia_polska/pierogi/pierogi_ruskie/przepis.html", "Pierogi ruskie", "", ""),
            "6-ania" to WebHit(AniaGotuje, "https://aniagotuje.pl/przepis/ryba-po-grecku", "Ryba po grecku", "", ""),
            "7-doradca" to WebHit(DoradcaSmaku, "https://www.doradcasmaku.pl/przepis-makowiec-japonski-376765", "Makowiec japoński", "", ""),
            "8-przepisownia" to WebHit(Przepisownia, "https://www.przepisownia.pl/inne-dania-glowne-przepisy/pierogi-maryny/720vgkmg-255ca-821973-cfcd2-ln5thyjb", "Pierogi maryny", "", ""),
            "9-respo" to WebHit(CentrumRespo, "https://centrumrespo.pl/przepisy/zupa-grzybowa-z-pieczonym-dorszem/", "Zupa grzybowa z pieczonym dorszem", "", ""),
            "10-zmiksowane" to WebHit(Zmiksowane, "https://www.zmiksowane.com/przepis/wigilijna-zupa-rybna-z-kluseczkami/", "Wigilijna zupa rybna z kluseczkami", "", ""),
            "11-tygotujesz" to WebHit(TyGotujesz, "https://tygotujesz.pl/przepisy/tarta-a-la-banoffee-pie", "Tarta à la banoffee pie", "", ""))) {
            activity.push(WebRecipeScreen(activity, hit))
            waitFor("recette") { seen("Składniki").isNotEmpty() }
            repeat(40) { idle() }
            screenshot("web-$n")
            find(android.widget.ImageView::class.java).firstOrNull { it.hasOnClickListeners() && it.drawable != null }?.let {
                it.performClick()
                repeat(20) { idle() }
                settle()
                screenshot("web-$n-photo")
                activity.closeOverlay()
            }
            activity.current!!.onKnob(4)
            activity.current!!.onKnobPress()
            activity.current!!.onKnob(3)
            pass(1_000)
            screenshot("web-$n-scrolled")
            activity.back()
        }
    }
}
