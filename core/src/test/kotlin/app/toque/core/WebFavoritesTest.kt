package app.toque.core

import app.toque.core.json.Json
import app.toque.core.recipes.ChipSelection
import app.toque.core.recipes.RecipeChip
import app.toque.core.recipes.RecipeSort
import app.toque.core.web.AniaGotuje
import app.toque.core.web.KwestiaSmaku
import app.toque.core.web.RecipeSite
import app.toque.core.web.WebFavorite
import app.toque.core.web.WebFavorites
import app.toque.core.web.WebHit
import app.toque.core.web.WebRating
import app.toque.core.web.WebRecipe
import app.toque.core.web.WebSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebFavoritesTest {
    private fun favorite(title: String, site: RecipeSite = AniaGotuje, rating: WebRating? = null): WebFavorite {
        val url = site.home + "przepis/" + title.length
        return WebFavorites.of(WebHit(site, url, title, "", "", rating),
            WebRecipe(site, url, title, "https://cdn.x.com/1.jpg", "Wstęp \"z cudzysłowem\"", listOf("6 porcji"),
                listOf(WebSection("Ciasto", listOf("mąka pszenna", "woda")), WebSection("", listOf("sól"))),
                listOf(WebSection("", listOf("Zagnieć.", "Gotuj.")))))
    }

    private val onlyFavorites = ChipSelection.of(RecipeChip.FAVORITES)

    @Test fun theFileGivesBackTheWholeRecipe() {
        val all = listOf(favorite("Pierogi", rating = WebRating(4.8, 12)), favorite("Żurek", KwestiaSmaku))
        val back = WebFavorites.decode(WebFavorites.encode(all))
        assertEquals(all.map { it.hit }, back.map { it.hit })
        assertEquals(all[1].recipe, back[1].recipe)
        assertEquals(all[0].recipe.steps, back[0].recipe.steps)
        assertEquals("photo de la page, faute de photo dans la liste", "https://cdn.x.com/1.jpg", back[0].hit.image)
        assertEquals(WebRating(4.8, 12), back[0].hit.rating)
    }

    @Test fun anUnknownSiteIsSkippedAndABrokenFileIsSaid() {
        val json = WebFavorites.encode(listOf(favorite("Pierogi")))
        assertTrue(WebFavorites.decode(json.replace("https://aniagotuje.pl", "https://example.com")).isEmpty())
        assertThrows(Json.ParseException::class.java) { WebFavorites.decode(json.dropLast(5)) }
    }

    @Test fun titleAndIngredientsAreSearchedWithoutAccents() {
        val f = favorite("Żurek na zakwasie")
        for (q in listOf("", "zurek", "ZAKW", "żurek, mąka", "sol")) assertTrue(q, f.matches(q))
        for (q in listOf("kurczak", "zurek kurczak", "urek")) assertFalse(q, f.matches(q))
    }

    @Test fun theyJoinTheFavoritesOnlyWhenThatIsTheOnlyFilter() {
        val web = listOf(favorite("Żurek"), favorite("Barszcz biały", KwestiaSmaku, WebRating(4.5, 3)))
        fun titles(s: ChipSelection, q: String = "", o: RecipeSort = RecipeSort.TITLE) =
            WebFavorites.merge(emptyList(), web, s, q, o).map { it.entry.title }
        assertEquals(listOf("Barszcz biały", "Żurek"), titles(onlyFavorites))
        assertEquals(listOf("Żurek"), titles(onlyFavorites, "zur"))
        assertEquals("Barszcz biały", titles(onlyFavorites, o = RecipeSort.RATING).first())
        assertTrue(titles(ChipSelection()).isEmpty())
        assertTrue(titles(onlyFavorites.copy(quick = true)).isEmpty())
    }
}
