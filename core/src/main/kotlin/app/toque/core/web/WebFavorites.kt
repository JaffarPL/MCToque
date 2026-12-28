package app.toque.core.web

import app.toque.core.json.Json
import app.toque.core.json.int
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.json.str
import app.toque.core.recipes.ChipSelection
import app.toque.core.recipes.RecipeChip
import app.toque.core.recipes.RecipeSort
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.SearchIndex
import app.toque.core.recipes.TextNorm

/** Recette d'un site mise en favori : gardée entière, elle s'ouvre tout de suite, même sans réseau. */
class WebFavorite(val hit: WebHit, val recipe: WebRecipe) {
    val url: String get() = hit.url

    /** Titre et ingrédients, pour la recherche dans les favoris. */
    private val words: String by lazy {
        " " + TextNorm.normalize((listOf(hit.title) + recipe.ingredients.flatMap { it.lines }).joinToString(" "))
    }

    /** Chaque mot tapé (espaces ou virgules) commence un mot du titre ou des ingrédients. */
    fun matches(query: String): Boolean =
        TextNorm.normalize(query).split(' ').filter { it.isNotEmpty() }.all { " $it" in words }

    /** Fiche pour la liste des recettes : l'adresse sert d'identifiant, le site de catégorie. */
    fun entry(): SearchIndex.Entry = SearchIndex.Entry(
        id = url, title = hit.title, category = hit.site.name, tags = emptyList(), favorite = true, source = RecipeSource.USER,
        totalMinutes = 0, image = hit.image, machineSteps = 0, normTitle = TextNorm.normalize(hit.title),
        rating = hit.rating?.value ?: 0.0, ratingCount = hit.rating?.votes ?: 0)
}

/** Les favoris du web : leur fichier, et leur place parmi les autres favoris. */
object WebFavorites {
    /** Favori fait de la fiche [hit] (titre, photo et note, qui peuvent y manquer) et de la page lue. */
    fun of(hit: WebHit, r: WebRecipe): WebFavorite = WebFavorite(
        hit.copy(title = r.title.ifEmpty { hit.title }, image = hit.image.ifEmpty { r.image }, rating = r.rating ?: hit.rating), r)

    /**
     * [hits] (recettes du catalogue) avec les favoris du web qui vont avec [query], dans l'ordre [sort].
     * Seulement quand « Favoris » est le seul filtre : les recettes du web n'ont ni catégorie ni durée sûre.
     */
    fun merge(hits: List<SearchIndex.Hit>, web: List<WebFavorite>, selection: ChipSelection, query: String, sort: RecipeSort): List<SearchIndex.Hit> {
        if (web.isEmpty() || selection != ChipSelection.of(RecipeChip.FAVORITES)) return hits
        val all = hits + web.filter { it.matches(query) }.map { SearchIndex.Hit(it.entry(), 0.0, 0) }.sortedBy { it.entry.normTitle }
        // Sans texte, la liste va de A à Z ; avec un texte, les recettes du catalogue d'abord, par pertinence.
        return if (sort == RecipeSort.TITLE && query.isBlank()) all.sortedBy { it.entry.normTitle } else RecipeSort.apply(all, sort)
    }

    fun encode(all: List<WebFavorite>): String = Json.write(all.map { f ->
        val r = f.recipe
        linkedMapOf("site" to f.hit.site.domain, "url" to f.hit.url, "title" to f.hit.title, "subtitle" to f.hit.subtitle,
            "image" to f.hit.image, "rating" to f.hit.rating?.value?.toString().orEmpty(), "votes" to (f.hit.rating?.votes ?: 0),
            "photo" to r.image, "intro" to r.intro, "facts" to r.facts,
            "ingredients" to sections(r.ingredients), "steps" to sections(r.steps))
    })

    /** Lève [Json.ParseException] si le fichier est abîmé ; une recette d'un site que Toque ne connaît plus est sautée. */
    fun decode(json: String): List<WebFavorite> = Json.parse(json).list().map { it.obj() }.mapNotNull { o ->
        val url = o.str("url").orEmpty()
        val site = RecipeSites.ALL.firstOrNull { it.domain == o.str("site") && it.owns(url) } ?: return@mapNotNull null
        val title = o.str("title").orEmpty()
        val rating = WebRating.of(o.str("rating"), (o.int("votes") ?: 0).toString())
        WebFavorite(WebHit(site, url, title, o.str("subtitle").orEmpty(), o.str("image").orEmpty(), rating),
            WebRecipe(site, url, title, o.str("photo").orEmpty(), o.str("intro").orEmpty(), o["facts"].list().map { it.toString() },
                sections(o["ingredients"]), sections(o["steps"]), rating))
    }.distinctBy { it.url }

    private fun sections(l: List<WebSection>) = l.map { linkedMapOf("title" to it.title, "lines" to it.lines) }

    private fun sections(v: Any?): List<WebSection> =
        v.list().map { it.obj() }.map { s -> WebSection(s.str("title").orEmpty(), s["lines"].list().map { it.toString() }) }
}
