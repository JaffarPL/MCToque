package app.toque.core

import app.toque.core.web.RecipeSites
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeSitesTest {
    private val site = RecipeSites.ALL.first { it.domain == "aniagotuje.pl" }

    @Test fun everySiteOwnsItsHomePage() {
        for (s in RecipeSites.ALL) assertTrue(s.name, s.owns(s.home))
    }

    @Test fun pagesAndSubdomainsStayInside() {
        for (u in listOf("https://aniagotuje.pl/przepis/x?a=1#b", "http://www.aniagotuje.pl/", "https://ANIAGOTUJE.PL"))
            assertTrue(u, site.owns(u))
    }

    @Test fun everythingElseStaysOutside() {
        for (u in listOf("https://example.com/", "https://notaniagotuje.pl/", "https://aniagotuje.pl.example.com/",
            "https://aniagotuje.pl@example.com/", "https://example.com/?u=aniagotuje.pl", "intent://aniagotuje.pl/",
            "file:///data/data/app.toque/", "javascript:alert(1)", "mailto:a@aniagotuje.pl", "about:blank", ""))
            assertFalse(u, site.owns(u))
    }
}
