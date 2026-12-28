package app.toque.core

import app.toque.core.web.AniaGotuje
import app.toque.core.web.HtmlNode
import app.toque.core.web.KwestiaSmaku
import app.toque.core.web.RecipeSites
import app.toque.core.web.SiteChangedException
import app.toque.core.web.WebHit
import app.toque.core.web.WebRating
import app.toque.core.web.WebSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages réduites à la structure des deux sites (décembre 2026), avec des textes inventés. */
class RecipeSitesTest {
    @Test fun onlyPagesOfTheSiteAreItsOwn() {
        for (u in listOf("https://aniagotuje.pl/przepis/x?a=1", "https://www.aniagotuje.pl/", "https://ANIAGOTUJE.PL")) assertTrue(u, AniaGotuje.owns(u))
        for (u in listOf("https://example.com/", "http://aniagotuje.pl/", "https://notaniagotuje.pl/", "https://aniagotuje.pl.example.com/",
            "https://aniagotuje.pl@example.com/", "file:///data/", "javascript:alert(1)", "")) assertFalse(u, AniaGotuje.owns(u))
    }

    @Test fun searchAddresses() {
        assertEquals("https://www.kwestiasmaku.com/szukaj?search_api_views_fulltext=%C5%BCurek+bia%C5%82y", KwestiaSmaku.searchUrl(" żurek biały ", 1))
        assertEquals("https://www.kwestiasmaku.com/szukaj?search_api_views_fulltext=a%26b&page=1", KwestiaSmaku.searchUrl("a&b", 2))
        assertEquals("https://aniagotuje.pl/szukaj?s=zupa", AniaGotuje.searchUrl("zupa", 1))
        assertEquals("https://aniagotuje.pl/szukaj/strona/3?s=zupa", AniaGotuje.searchUrl("zupa", 3))
    }

    private fun kwestiaCard(href: String, title: String) = """<div class="node node-przepis node-promoted node-teaser view-mode-teaser">
        <div class="field field-name-field-zdjecie1"><a href="$href"><img src="https://www.kwestiasmaku.com/files/a.jpg?itok=1"></a></div>
        <div class="field field-name-title"><h2><a href="$href">$title</a></h2></div>
        <h2 class="field field-name-field-podtytul"> Prosta &quot;domowa&quot; </h2>
        <select data-average-stars="4.67"><option>5</option></select><div>(<span class="fivestar_votes_count">1 635</span>)</div></div>"""

    @Test fun kwestiaSearch() {
        val html = """<h1 class="page-header">Wyniki wyszukiwania</h1>""" + kwestiaCard("/przepis/proba", "Pr&oacute;ba &amp; test") +
            kwestiaCard("https://example.com/reklama", "Reklama") +
            """<ul class="pagination"><li class="next last"><a href="/szukaj?page=1">dalej</a></li></ul>"""
        val r = KwestiaSmaku.readSearch(html, "x", 1)
        assertEquals(listOf(WebHit(KwestiaSmaku, "https://www.kwestiasmaku.com/przepis/proba", "Próba & test", "Prosta \"domowa\"",
            "https://www.kwestiasmaku.com/files/a.jpg?itok=1", WebRating(4.67, 1635))), r.hits)
        assertTrue(r.more)
        val none = KwestiaSmaku.readSearch("""<h1 class="page-header">Wyniki wyszukiwania</h1>""", "x", 1)
        assertTrue(none.hits.isEmpty())
        assertFalse(none.more)
    }

    @Test fun aniaSearch() {
        val html = """<article class="res-col"><a href="/przepis/proba"><h2>Próba</h2></a><a href="/przepis/proba"><img src="https://cdn.x.com/1500.jpg"
            srcset="https://cdn.x.com/180.jpg 180w, https://cdn.x.com/360.jpg 360w, https://cdn.x.com/720.jpg 720w"></a>
            <a href="/przepis/proba#vote">4.8</a></article><a href="/szukaj/strona/2?s=x">2</a><a href="/szukaj/strona/22?s=x">22</a>"""
        val r = AniaGotuje.readSearch(html, "x", 1)
        assertEquals(listOf(WebHit(AniaGotuje, "https://aniagotuje.pl/przepis/proba", "Próba", "", "https://cdn.x.com/360.jpg", WebRating(4.8, 0))), r.hits)
        assertTrue(r.more)
        assertFalse(AniaGotuje.readSearch(html, "x", 2).more)
        assertTrue(AniaGotuje.readSearch("<p>Brak wyników. Wyszukaj ponownie</p>", "x", 1).hits.isEmpty())
    }

    @Test fun kwestiaRecipe() {
        val r = KwestiaSmaku.readRecipe("""<h1 class="page-header">Próba</h1><img itemprop="image" src="https://www.kwestiasmaku.com/files/p.jpg">
            <div itemprop=name><h1 class="przepis page-header">Próba</h1></div>
            <div class="field field-name-field-uwagi-wstepne"><p><strong>Wstęp</strong> do próby.</p></div>
            <div class="field field-name-field-ilosc-porcji"> 4 porcje </div>
            <div class="field field-name-field-skladniki"><ul><li> 1 kg mąki</li></ul><div class="wyroznione"> Sos</div><ul><li>sól</li><li>pieprz</li></ul></div>
            <div class="group-przepis"><h3>Przygotowanie</h3><div class="field field-name-field-przygotowanie"><ul><li>Wymieszać <strong>mąkę </strong>.</li><li>Upiec.</li></ul></div></div>
            <div class="group-wskazowki"><h3 class="field-label"> Wskazówki </h3><div class="field field-name-field-wskazowki"><p>Podawać z <a href="/x">sosem</a>.</p></div></div>
            <span class="total-votes">(<span >231</span> głosów)</span><select data-average-stars="4.56"></select>
            <div class="group-note"><a>Dodaj notatkę</a></div>""", "https://www.kwestiasmaku.com/przepis/proba")
        assertEquals("Próba", r.title)
        assertEquals("https://www.kwestiasmaku.com/files/p.jpg", r.image)
        assertEquals("Wstęp do próby.", r.intro)
        assertEquals(WebRating(4.56, 231), r.rating)
        assertEquals(listOf("4 porcje"), r.facts)
        assertEquals(listOf(WebSection("", listOf("1 kg mąki")), WebSection("Sos", listOf("sól", "pieprz"))), r.ingredients)
        assertEquals(listOf(WebSection("", listOf("Wymieszać mąkę .", "Upiec.")), WebSection("Wskazówki", listOf("Podawać z sosem."))), r.steps)
    }

    @Test fun aniaRecipe() {
        val r = AniaGotuje.readRecipe("""<div class="col-12 article-main-img"><img src="https://cdn.x.com/a.jpg"></div><h1 itemprop="name">Próba</h1>
            <div class="article-intro"><p>Wstęp.</p><p>Dalej.</p></div>
            <p class="recipe-info"><strong>Czas przygotowania:</strong> 40 minut<br><strong>Liczba porcji:</strong> 6 <br>
            <span class="nutrition-info">100 kcal</span><strong>Dieta:</strong> keto<br></p>
            <section class="post-ingredients-group"><button class="ing-header post-ingredients-group-toggle"><strong>Składniki</strong></button><ul>
            <li><span itemprop="recipeIngredient"><span class="ingredient-name">mąka</span><span class="qty ingredient-qty"> 80 g</span></span></li>
            <li><span itemprop="recipeIngredient"><span class="ingredient-name">sól</span></span></li></ul></section>
            <div class="step" itemprop="recipeInstructions"><meta itemprop="position" content="1"><div class="step-name"> Krok 1: <span itemprop="name">Mieszaj</span> </div>
            <div class="step-text" itemprop="text"><p>Raz.</p><p>Dwa.&nbsp;</p><div><img src="x.jpg"></div></div></div>
            <script>x={voting:a,votes:8603,score:4.84,related:[]}</script>""", "https://aniagotuje.pl/przepis/proba")
        assertEquals("Próba", r.title)
        assertEquals("Wstęp.", r.intro)
        assertEquals(WebRating(4.84, 8603), r.rating)
        assertEquals(listOf("Czas przygotowania: 40 minut", "Liczba porcji: 6"), r.facts)
        assertEquals(listOf(WebSection("", listOf("mąka – 80 g", "sól"))), r.ingredients)
        assertEquals(listOf(WebSection("Krok 1: Mieszaj", listOf("Raz.", "Dwa."))), r.steps)
    }

    @Test fun noVotesMeansNoRating() {
        for (v in listOf(null, "", "0", "a", "5.1", "NaN")) assertEquals(v, null, WebRating.of(v, "3"))
        assertEquals(WebRating(5.0, 0), WebRating.of(" 5 ", null))
    }

    @Test fun anUnknownPageIsReportedNotShownEmpty() {
        for (s in RecipeSites.ALL) {
            assertThrows(SiteChangedException::class.java) { s.readSearch("<p>Przerwa techniczna</p>", "x", 1) }
            assertThrows(SiteChangedException::class.java) { s.readRecipe("<h1>Przerwa</h1>", s.home) }
        }
    }

    @Test fun brokenHtmlIsStillRead() {
        assertEquals("a < b c d", HtmlNode.parse("<div>a < b <!-- x > y --><p>c<p title='>'>d</i></div></div><script>if (a<b) '<p>'</script>").text())
        assertEquals("½ é &foo; ż", HtmlNode.parse("&frac12; &#233; &foo; &#x17C;").text())
        HtmlNode.parse("<div>".repeat(50_000) + "x").text()
        HtmlNode.parse("<a href=\"x")
        HtmlNode.parse("<")
    }

    @Test fun resultsAlternateBetweenSites() {
        fun h(n: String) = WebHit(AniaGotuje, n, n, "", "")
        assertEquals(listOf("a", "x", "b", "c"), RecipeSites.interleave(listOf(listOf(h("a"), h("b"), h("c")), listOf(h("x")))).map { it.title })
        assertTrue(RecipeSites.interleave(emptyList()).isEmpty())
    }
}
