package app.toque.core

import app.toque.core.web.CentrumRespo
import app.toque.core.web.DoradcaSmaku
import app.toque.core.web.Przepisownia
import app.toque.core.web.TyGotujesz
import app.toque.core.web.WebHit
import app.toque.core.web.WebRating
import app.toque.core.web.WebSection
import app.toque.core.web.Zmiksowane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages réduites à la structure des sites (décembre 2026), avec des textes inventés. */
class MoreRecipeSitesTest {
    @Test fun searchAddresses() {
        assertEquals("https://www.doradcasmaku.pl/przepisy-polecane-zupa+z+%C5%BCurku", DoradcaSmaku.searchUrl("zupa z żurku", 1))
        assertEquals("https://www.doradcasmaku.pl/przepisy-polecane-zupa,2", DoradcaSmaku.searchUrl("zupa", 2))
        assertEquals("https://www.przepisownia.pl/wyszukaj?search=zupa&page=3", Przepisownia.searchUrl("zupa", 3))
        assertEquals("https://centrumrespo.pl/przepisy/?s=zupa&type=przepisy", CentrumRespo.searchUrl("zupa", 1))
        assertEquals("https://centrumrespo.pl/przepisy/page/2/?s=zupa&type=przepisy", CentrumRespo.searchUrl("zupa", 2))
        assertEquals("https://www.zmiksowane.com/wyszukiwarka/page/2/?kluczowe=a%26b", Zmiksowane.searchUrl("a&b", 2))
        assertEquals("https://tygotujesz.pl/przepisy#zupa-1", TyGotujesz.searchUrl("zupa", 1))
    }

    private fun data(more: String) = """<script type="application/ld+json">{"@type":"WebSite"}</script><script type="application/ld+json">{niepoprawne</script>
        <script type="application/ld+json">{"@graph":[{"@type":"ImageObject","@id":"#img","url":"https://x.com/a.jpg"},
        {"@type":"Recipe","name":"Pr\u00f3ba &amp; test","description":"Wst\u0119p.","totalTime":"PT1H30M","recipeYield":"2 porcje",
        "aggregateRating":{"ratingValue":"4.87","ratingCount":"23"},"image":{"@id":"#img"},$more}]}</script>"""

    @Test fun doradcaSmaku() {
        val r = DoradcaSmaku.readSearch("""<div class="recipes-search-list-page"><article><a href="/przepis-proba-1"><img src="https://x.com/a.jpg"><span> Próba </span></a></article></div>
            <a href="/przepisy-polecane-x,2?tag=0">2</a>""", "x", 1)
        assertEquals(listOf(WebHit(DoradcaSmaku, "https://www.doradcasmaku.pl/przepis-proba-1", "Próba", "", "https://x.com/a.jpg")), r.hits)
        assertTrue(r.more)
        assertTrue(DoradcaSmaku.readSearch("""<div class="recipes-search-list-page">Nie znaleźliśmy przepisów</div>""", "x", 1).hits.isEmpty())

        val data = data(""""recipeIngredient":["jajko 1 sztuka"],"recipeInstructions":["Raz, dwa.  Trzy."]""")
        val recipe = DoradcaSmaku.readRecipe("$data<ul><li>Raz</li></ul><p>Inny tekst.</p><p>Raz, <b>dwa</b>.</p><p>Trzy.</p>", "u")
        assertEquals("Próba & test", recipe.title)
        assertEquals("https://x.com/a.jpg", recipe.image)
        assertEquals("la grande photo", "https://x.com/grande.jpg",
            DoradcaSmaku.readRecipe("<meta property=\"og:image\" content=\"https://x.com/grande.jpg\"/>$data", "u").image)
        assertEquals(WebRating(4.87, 23), recipe.rating)
        assertEquals(listOf("Czas przygotowania: 1 godz. 30 min", "Porcje: 2"), recipe.facts)
        assertEquals(listOf(WebSection("", listOf("Raz, dwa.", "Trzy."))), recipe.steps)
        assertEquals("sans les paragraphes, le texte d'un bloc", listOf(WebSection("", listOf("Raz, dwa. Trzy."))), DoradcaSmaku.readRecipe(data, "u").steps)
    }

    @Test fun przepisownia() {
        val r = Przepisownia.readSearch("""<div id="recipe-list"><div id="cat_1"><a class="recipe-link" href="/a/b/1"><img src="https://x.com/a.jpg"></a>
            <div class="recipe-stars rating-stars" data-average="3.52"></div><span class="rate-count"> (31) </span><a class="fw-bold recipe-link" href="/a/b/1">Próba</a></div></div>
            <a href="/wyszukaj?search=x&amp;page=2">2</a>""", "x", 1)
        assertEquals(listOf(WebHit(Przepisownia, "https://www.przepisownia.pl/a/b/1", "Próba", "", "https://x.com/a.jpg", WebRating(3.52, 31))), r.hits)
        assertTrue(r.more)
        assertTrue(Przepisownia.readSearch("""<input id="recipe-auto-suggestions">""", "x", 1).hits.isEmpty())

        val step = """<div itemprop="itemListElement"><meta itemprop="name" content="R..."><li><span itemprop="text">"""
        val recipe = Przepisownia.readRecipe("""<meta itemprop="name" content="Próba"><img class="img-fluid recipe-main-image" src="https://x.com/a.jpg">
            <div itemprop="aggregateRating"><meta itemprop="ratingValue" content="5"><meta itemprop="reviewCount" content="2"></div>
            <meta itemprop="totalTime" content="PT40M"><span itemprop="recipeYield"> 0 </span>
            <div id="ingredient-section"><div><p class="h5"> farsz </p><ul><li itemprop="recipeIngredient"><span>100</span><span> g</span><span> sera</span></li></ul></div></div>
            <div itemprop="recipeInstructions"><h5 itemprop="name">farsz</h5>${step}Zmielić.<br> - - -</span></li></div></div>
            <div itemprop="recipeInstructions">${step}Wpisz tutaj kroki przygotowania przepisu</span></li></div></div><div itemprop="recipeHint">Smacznego.</div>""", "u")
        assertEquals(WebRating(5.0, 2), recipe.rating)
        assertEquals(listOf("Czas przygotowania: 40 min"), recipe.facts)
        assertEquals(listOf(WebSection("farsz", listOf("100 g sera"))), recipe.ingredients)
        assertEquals(listOf(WebSection("farsz", listOf("Zmielić.")), WebSection("Porady", listOf("Smacznego."))), recipe.steps)
    }

    @Test fun centrumRespo() {
        val r = CentrumRespo.readSearch("""<div class="recipes__wrapper"></div><a class="single-przepis__link" href="https://centrumrespo.pl/przepisy/proba/">
            <img class="single-przepis__symbol" src="https://x.com/i.svg"><img class="single-przepis__image" src="https://x.com/a.png"><h4 class="single-przepis__title">Próba</h4></a>""", "x", 1)
        assertEquals(listOf(WebHit(CentrumRespo, "https://centrumrespo.pl/przepisy/proba/", "Próba", "", "https://x.com/a.png")), r.hits)
        assertFalse(r.more)

        val data = data(""""recipeIngredient":["1.5 g tymianku"],"recipeInstructions":[{"@type":"HowToStep","text":"Raz."},{"@type":"HowToStep","text":"Dwa."}]""")
        val row = """<table><tr class="ingredients-table__row single-ingredient"><td><div class="single-ingredient__amount"><span>0,5</span></div></td><td>
            <div class="single-ingredient__name"><span>łyżeczki</span>&nbsp;<span>tymianku</span></div><div class="single-ingredient__weight"><span>1,5</span>&nbsp;g</div></td></tr></table>"""
        val recipe = CentrumRespo.readRecipe(data + row, "u")
        assertEquals(listOf(WebSection("", listOf("0,5 łyżeczki tymianku (1,5 g)"))), recipe.ingredients)
        assertEquals(listOf(WebSection("", listOf("Raz.", "Dwa."))), recipe.steps)
        assertEquals(listOf(WebSection("", listOf("1.5 g tymianku"))), CentrumRespo.readRecipe(data, "u").ingredients)
    }

    @Test fun zmiksowane() {
        fun card(n: Int, stars: String) = """<article class="zmx-card"><a href="/przepis/p$n/"><img src="https://x.com/a.webp"></a>
            <h3 class="zmx-card-title"><a href="https://www.zmiksowane.com/przepis/p$n/">P$n</a></h3><span class="zmx-stars" title="$stars"></span></article>"""
        val r = Zmiksowane.readSearch(card(1, "Ocena 4,8/5 (12)") + card(2, "Brak ocen") + """<a href="https://www.zmiksowane.com/wyszukiwarka/page/2/?kluczowe=x">2</a>""", "x", 1)
        assertEquals(listOf(WebRating(4.8, 12), null), r.hits.map { it.rating })
        assertTrue(r.more)
        assertTrue(Zmiksowane.readSearch("<p>Nie znaleziono przepisów</p>", "x", 1).hits.isEmpty())

        val recipe = Zmiksowane.readRecipe(data(""""recipeIngredient":["a"],"recipeInstructions":[{"text":"b"}]""") +
            """<section class="zmx-box zmx-ing"><h2>Składniki</h2><h3>Wywar</h3><ul><li><label><input type="checkbox"> <span>1 l wody</span></label></li></ul>
            <h3>Kluski</h3><ul><li>mąka</li></ul></section><section class="zmx-prep"><h2>Przygotowanie</h2><ol><li><div><p>Gotować <strong>5 min</strong>.</p></div></li></ol></section>""", "u")
        assertEquals(listOf(WebSection("Wywar", listOf("1 l wody")), WebSection("Kluski", listOf("mąka"))), recipe.ingredients)
        assertEquals(listOf(WebSection("", listOf("Gotować 5 min."))), recipe.steps)
    }

    @Test fun tyGotujeszIsSearchedByTitle() {
        val list = (1..13).joinToString("") { "<a href='/przepisy/z$it'>Żurek nr $it</a>" } + "<a href='/przepisy/l'>Łosoś z koprem</a><a href='/blog/x'>Żurek</a>"
        val first = TyGotujesz.readSearch(list, "zurek", 1)
        assertEquals(12, first.hits.size)
        assertTrue(first.more)
        assertEquals(listOf("Żurek nr 13"), TyGotujesz.readSearch(list, "ŻUREK", 2).hits.map { it.title })
        assertEquals(listOf("https://tygotujesz.pl/przepisy/l"), TyGotujesz.readSearch(list, "koprem losos", 1).hits.map { it.url })
        assertTrue(TyGotujesz.readSearch(list, "bigos", 1).hits.isEmpty())

        val recipe = TyGotujesz.readRecipe("""<article><h1>Próba</h1><p>Czas przygotowania: 90 min</p><h2 id="skladniki">Składniki</h2><ul><li>Ciasto: 200 g mąki</li><li>1 jajko</li><li>Masa: mleko</li></ul>
            <h2 id="przygotowanie">Przygotowanie</h2><div>1. Raz.
            2. Dwa.</div></article>""", "u")
        assertEquals(listOf(WebSection("Ciasto", listOf("200 g mąki", "1 jajko")), WebSection("Masa", listOf("mleko"))), recipe.ingredients)
        assertEquals(listOf(WebSection("", listOf("1. Raz.", "2. Dwa."))), recipe.steps)
        assertEquals(null, recipe.rating)
    }
}
