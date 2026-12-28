package app.toque.core.web

import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.json.str
import java.text.Normalizer

/** Données « Recipe » de schema.org qu'une page donne aux moteurs de recherche, en JSON dans un script. */
internal class RecipeData private constructor(private val r: Map<String, Any?>, private val nodes: List<Map<String, Any?>>) {
    fun text(key: String): String = plain(r.str(key).orEmpty())

    val image: String get() {
        val v = r["image"].let { if (it is List<*>) it.lastOrNull() else it }
        if (v is String) return v
        // Une image peut être décrite plus loin dans la page, sous son identifiant.
        return v.obj().str("url") ?: nodes.firstOrNull { it["@id"] != null && it["@id"] == v.obj()["@id"] }?.str("url").orEmpty()
    }

    val rating: WebRating? get() = r["aggregateRating"].obj().let { WebRating.of(it.str("ratingValue"), it.str("ratingCount") ?: it.str("reviewCount")) }

    val ingredients: List<String> get() = r["recipeIngredient"].list().map { plain(it as? String ?: "") }.filter { it.isNotEmpty() }

    val steps: List<String> get() = r["recipeInstructions"].list().map { plain(it as? String ?: it.obj().str("text").orEmpty()) }.filter { it.isNotEmpty() }

    /** Portions et durée totale, avec les mots des sites (en polonais, comme leurs recettes). */
    val facts: List<String> get() = listOfNotNull(
        duration(r.str("totalTime"))?.let { "Czas przygotowania: $it" },
        text("recipeYield").takeIf { it.isNotEmpty() }?.let { "Porcje: ${it.removeSuffix(" porcji").removeSuffix(" porcje")}" })

    companion object {
        private const val END = "</script>"

        fun of(html: String): RecipeData? {
            var at = 0
            while (true) {
                at = html.indexOf("application/ld+json", at)
                if (at < 0) return null
                val from = html.indexOf('>', at) + 1
                val to = html.indexOf(END, from)
                if (from == 0 || to < 0) return null
                at = to
                val v = try { Json.parse(html.substring(from, to).trim()) } catch (_: Json.ParseException) { continue }
                val top = if (v is List<*>) v else listOf(v)
                val nodes = top.flatMap { n -> n.obj()["@graph"]?.list() ?: listOf(n) }.map { it.obj() }
                nodes.firstOrNull { it["@type"] == "Recipe" }?.let { return RecipeData(it, nodes) }
            }
        }

        private fun plain(s: String): String = HtmlNode.clean(HtmlNode.unescape(s))

        private val DURATION = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:\d+S)?""")

        /** « PT1H30M » : « 1 godz. 30 min » ; null sans durée. */
        fun duration(iso: String?): String? {
            val (h, m) = DURATION.matchEntire(iso.orEmpty())?.destructured ?: return null
            val minutes = (h.toIntOrNull() ?: 0) * 60 + (m.toIntOrNull() ?: 0)
            return listOfNotNull((minutes / 60).takeIf { it > 0 }?.let { "$it godz." }, (minutes % 60).takeIf { it > 0 }?.let { "$it min" })
                .joinToString(" ").ifEmpty { null }
        }
    }
}

private fun lines(l: List<String>): List<WebSection> = if (l.isEmpty()) emptyList() else listOf(WebSection("", l))

/** doradcasmaku.pl : la note n'est que sur la recette, pas dans la liste. */
object DoradcaSmaku : RecipeSite("Doradca smaku", "doradcasmaku.pl", "https://www.doradcasmaku.pl/") {
    override fun searchUrl(query: String, page: Int): String =
        "${home}przepisy-polecane-${encode(query)}" + if (page > 1) ",$page" else ""

    override fun hits(root: HtmlNode, query: String, page: Int): WebHits? {
        val list = root.byClass("recipes-search-list-page") ?: return null
        val cards = list.all { it.tag == "article" }
        val hits = cards.mapNotNull { card ->
            val link = card.first { it.tag == "a" && it.attr("href").startsWith("/przepis-") } ?: return@mapNotNull null
            WebHit(this, page(link.attr("href")) ?: return@mapNotNull null, link.text(), "",
                picture(card.first { it.tag == "img" }?.attr("src").orEmpty()))
        }
        if (hits.isEmpty() && (cards.isNotEmpty() || "Nie znaleźliśmy" !in list.text())) return null
        return WebHits(hits, root.first { it.tag == "a" && it.attr("href").substringBefore('?').endsWith(",${page + 1}") } != null)
    }

    override fun recipe(root: HtmlNode, html: String, url: String): WebRecipe? {
        val data = RecipeData.of(html) ?: return null
        // Les étapes sont d'un bloc dans les données : la page a les mêmes phrases, en paragraphes.
        val whole = letters(data.steps.joinToString(" "))
        val paragraphs = root.all { it.tag == "p" }.map { it.text() }
            .filter { t -> letters(t).let { it.isNotEmpty() && it in whole } }.distinct()
        val steps = if (letters(paragraphs.joinToString("")).length >= whole.length * 9 / 10) paragraphs else data.steps
        // La photo des données est une vignette (200 x 140) ; celle d'og:image est la grande.
        val photo = root.first { it.tag == "meta" && it.attr("property") == "og:image" }?.attr("content")?.takeIf { it.isNotEmpty() }
        return WebRecipe(this, url, data.text("name"), picture(photo ?: data.image), data.text("description"), data.facts,
            lines(data.ingredients), lines(steps), data.rating)
    }

    private fun letters(s: String) = s.filter { it.isLetterOrDigit() }
}

/** Étape que l'auteur a laissée telle que le site la propose. */
private const val EMPTY_STEP = "Wpisz tutaj kroki przygotowania przepisu"

/** przepisownia.pl (Vorwerk) : recettes d'utilisateurs pour Thermomix, balisées selon schema.org (itemprop). */
object Przepisownia : RecipeSite("Przepisownia", "przepisownia.pl", "https://www.przepisownia.pl/") {
    override fun searchUrl(query: String, page: Int): String =
        "${home}wyszukaj?search=${encode(query)}" + if (page > 1) "&page=$page" else ""

    override fun hits(root: HtmlNode, query: String, page: Int): WebHits? {
        val list = root.first { it.attr("id") == "recipe-list" }
            // Rien trouvé : la page garde son champ de recherche, sans liste.
            ?: return if (root.first { it.attr("id") == "recipe-auto-suggestions" } != null) WebHits(emptyList(), false) else null
        val cards = list.all { it.attr("id").startsWith("cat_") }
        val hits = cards.mapNotNull { card ->
            val link = card.first { it.tag == "a" && it.hasClass("recipe-link") && it.text().isNotEmpty() } ?: return@mapNotNull null
            WebHit(this, page(link.attr("href")) ?: return@mapNotNull null, link.text(), "",
                picture(card.first { it.tag == "img" }?.attr("src").orEmpty()),
                WebRating.of(card.byClass("rating-stars")?.attr("data-average"), card.byClass("rate-count")?.text()))
        }
        if (hits.isEmpty() && cards.isNotEmpty()) return null
        return WebHits(hits, root.first { it.tag == "a" && it.attr("href").endsWith("&page=${page + 1}") } != null)
    }

    override fun recipe(root: HtmlNode, html: String, url: String): WebRecipe {
        val ingredients = ArrayList<WebSection>()
        val box = root.first { it.attr("id") == "ingredient-section" }
        for (list in box?.all { it.tag == "ul" }.orEmpty()) {
            val items = list.all { it.attr("itemprop") == "recipeIngredient" }.map { it.text() }.filter { it.isNotEmpty() }
            if (items.isNotEmpty()) ingredients += WebSection(list.parent?.first { it.tag == "p" }?.text().orEmpty(), items)
        }
        val steps = root.all { it.attr("itemprop") == "recipeInstructions" }.map { s ->
            WebSection(s.first { it.tag == "h5" }?.text().orEmpty(),
                s.all { it.attr("itemprop") == "text" }.map { it.text().trimEnd(' ', '-') }.filter { it.isNotEmpty() && it != EMPTY_STEP })
        }.filter { it.lines.isNotEmpty() }
        val hint = root.byProp("recipeHint")?.text().orEmpty()
        fun meta(prop: String) = root.byProp(prop)?.attr("content")
        val portions = root.byProp("recipeYield")?.text()?.toIntOrNull()?.takeIf { it > 0 }
        return WebRecipe(this, url, root.first { it.tag == "meta" && it.attr("itemprop") == "name" }?.attr("content").orEmpty(),
            picture(root.byClass("recipe-main-image")?.attr("src").orEmpty()), "",
            listOfNotNull(RecipeData.duration(meta("totalTime"))?.let { "Czas przygotowania: $it" }, portions?.let { "Porcje: $it" }),
            ingredients, if (hint.isEmpty()) steps else steps + WebSection("Porady", listOf(hint)),
            root.byProp("aggregateRating")?.let { r ->
                WebRating.of(r.byProp("ratingValue")?.attr("content"), r.byProp("reviewCount")?.attr("content"))
            })
    }
}

/** centrumrespo.pl : la note n'est que sur la recette, pas dans la liste. */
object CentrumRespo : RecipeSite("Centrum Respo", "centrumrespo.pl", "https://centrumrespo.pl/") {
    override fun searchUrl(query: String, page: Int): String =
        "${home}przepisy/" + (if (page > 1) "page/$page/" else "") + "?s=${encode(query)}&type=przepisy"

    override fun hits(root: HtmlNode, query: String, page: Int): WebHits? {
        if (root.byClass("recipes__wrapper") == null) return null
        val cards = root.all { it.tag == "a" && it.hasClass("single-przepis__link") }
        val hits = cards.mapNotNull { card ->
            WebHit(this, page(card.attr("href")) ?: return@mapNotNull null, card.byClass("single-przepis__title")?.text().orEmpty(), "",
                picture(card.byClass("single-przepis__image")?.attr("src").orEmpty()))
        }.filter { it.title.isNotEmpty() }
        if (hits.isEmpty() && cards.isNotEmpty()) return null
        return WebHits(hits, root.first { it.tag == "a" && "/przepisy/page/${page + 1}/" in it.attr("href") } != null)
    }

    override fun recipe(root: HtmlNode, html: String, url: String): WebRecipe? {
        val data = RecipeData.of(html) ?: return null
        // Le tableau dit « 0,5 łyżeczki tymianku (1,5 g) » là où les données n'ont que les grammes.
        val table = root.all { it.tag == "tr" && it.hasClass("single-ingredient") }.map { row ->
            val line = HtmlNode.clean(row.byClass("single-ingredient__amount")?.text().orEmpty() + " " + row.byClass("single-ingredient__name")?.text().orEmpty())
            val weight = row.byClass("single-ingredient__weight")?.text().orEmpty()
            if (weight.isEmpty()) line else "$line ($weight)"
        }.filter { it.isNotEmpty() }
        return WebRecipe(this, url, data.text("name"), picture(data.image), data.text("description"), data.facts,
            lines(table.ifEmpty { data.ingredients }), lines(data.steps), data.rating)
    }
}

/** zmiksowane.com : recettes pour Thermomix. */
object Zmiksowane : RecipeSite("Zmiksowane", "zmiksowane.com", "https://www.zmiksowane.com/") {
    override fun searchUrl(query: String, page: Int): String =
        "${home}wyszukiwarka/" + (if (page > 1) "page/$page/" else "") + "?kluczowe=${encode(query)}"

    /** « Ocena 4,8/5 (12) » ; « Brak ocen » sans vote. */
    private val STARS = Regex("""([\d.,]+)/5 \((\d+)\)""")

    override fun hits(root: HtmlNode, query: String, page: Int): WebHits? {
        val cards = root.all { it.tag == "article" && it.hasClass("zmx-card") }
        val hits = cards.mapNotNull { card ->
            val link = card.byClass("zmx-card-title")?.first { it.tag == "a" } ?: return@mapNotNull null
            WebHit(this, page(link.attr("href")) ?: return@mapNotNull null, link.text(), "", picture(card.first { it.tag == "img" }, 360),
                STARS.find(card.byClass("zmx-stars")?.attr("title").orEmpty())?.let { WebRating.of(it.groupValues[1], it.groupValues[2]) })
        }
        if (hits.isEmpty() && (cards.isNotEmpty() || "Nie znaleziono" !in root.text())) return null
        return WebHits(hits, root.first { it.tag == "a" && "/wyszukiwarka/page/${page + 1}/" in it.attr("href") } != null)
    }

    override fun recipe(root: HtmlNode, html: String, url: String): WebRecipe? {
        val data = RecipeData.of(html) ?: return null
        return WebRecipe(this, url, data.text("name"),
            picture(root.byClass("zmx-hero-img")?.attr("src").orEmpty()).ifEmpty { picture(data.image) }, data.text("description"), data.facts,
            sections(root.byClass("zmx-ing")).ifEmpty { lines(data.ingredients) },
            sections(root.byClass("zmx-prep")).ifEmpty { lines(data.steps) }, data.rating)
    }
}

/**
 * tygotujesz.pl : recettes pour Thermomix. Sa recherche ne marche que dans un navigateur ; Toque cherche
 * donc les mots dans les titres de sa page « toutes les recettes ». Ses pages n'ont ni photo ni note.
 */
object TyGotujesz : RecipeSite("Ty gotujesz", "tygotujesz.pl", "https://tygotujesz.pl/") {
    private const val PER_PAGE = 12

    /** La recherche, après « # », n'est pas envoyée au site : elle distingue seulement les pages gardées en mémoire. */
    override fun searchUrl(query: String, page: Int): String = "${home}przepisy#${encode(query)}-$page"

    override fun hits(root: HtmlNode, query: String, page: Int): WebHits? {
        val all = root.all { it.tag == "a" && it.attr("href").startsWith("/przepisy/") }
        if (all.isEmpty()) return null
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        val found = all.filter { a -> fold(a.text()).let { t -> words.all { it in t } } }
            .mapNotNull { a -> page(a.attr("href"))?.let { WebHit(this, it, a.text(), "", "") } }.distinctBy { it.url }
        return WebHits(found.drop((page - 1) * PER_PAGE).take(PER_PAGE), found.size > page * PER_PAGE)
    }

    /** Sans majuscules ni signes : « żurek » se trouve aussi en tapant « zurek ». */
    private fun fold(s: String): String =
        Normalizer.normalize(HtmlNode.clean(s).lowercase(), Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.replace('ł', 'l')

    /** « Ciasto: 200 g mąki » : premier ingrédient de la partie « Ciasto ». */
    private val PART = Regex("""(\p{Lu}[^:]{2,60}): (.+)""")

    override fun recipe(root: HtmlNode, html: String, url: String): WebRecipe? {
        val article = root.first { it.tag == "article" } ?: return null
        /** Ce qui suit le titre d'une partie. */
        fun after(id: String): HtmlNode? = article.children.filterIsInstance<HtmlNode>().let { l ->
            l.getOrNull(l.indexOfFirst { it.attr("id") == id }.takeIf { it >= 0 }?.plus(1) ?: -1)
        }
        val ingredients = ArrayList<WebSection>()
        for (item in after("skladniki")?.all { it.tag == "li" }.orEmpty().map { it.text() }.filter { it.isNotEmpty() }) {
            val part = PART.matchEntire(item)
            if (part != null || ingredients.isEmpty()) ingredients += WebSection(part?.groupValues?.get(1).orEmpty(), emptyList())
            val last = ingredients.last()
            ingredients[ingredients.size - 1] = last.copy(lines = last.lines + (part?.groupValues?.get(2) ?: item))
        }
        // Une étape par ligne du texte.
        val steps = after("przygotowanie")?.children.orEmpty().flatMap { (it as? String)?.split('\n') ?: listOf((it as HtmlNode).text()) }
            .map { HtmlNode.clean(it) }.filter { it.isNotEmpty() }
        return WebRecipe(this, url, article.first { it.tag == "h1" }?.text().orEmpty(), "", "",
            article.children.filterIsInstance<HtmlNode>().filter { it.tag == "p" }.map { it.text() }.filter { ':' in it },
            ingredients, lines(steps))
    }
}
