package app.toque.core.web

import java.net.MalformedURLException
import java.net.URL
import java.net.URLEncoder

/** Note moyenne sur 5 donnée par les visiteurs du site ; [votes] : leur nombre, 0 si le site ne le dit pas. */
data class WebRating(val value: Double, val votes: Int) {
    companion object {
        /** Null sans note : aucune voix, ou un texte qui n'en est pas une. */
        fun of(value: String?, votes: String?): WebRating? {
            val v = value?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it > 0 && it <= 5 } ?: return null
            return WebRating(v, votes.orEmpty().filter { it.isDigit() }.toIntOrNull() ?: 0)
        }
    }
}

/** Une recette trouvée par la recherche d'un site. */
data class WebHit(val site: RecipeSite, val url: String, val title: String, val subtitle: String, val image: String,
    val rating: WebRating? = null)

/** Une page de résultats ; [more] : le site en a une autre après. */
class WebHits(val hits: List<WebHit>, val more: Boolean)

/** Partie d'une recette : son titre (vide s'il n'y en a pas) et ses lignes, ingrédients ou étapes. */
data class WebSection(val title: String, val lines: List<String>)

/** Recette lue sur un site, à lire telle quelle : aucun réglage du robot n'en est tiré. */
data class WebRecipe(
    val site: RecipeSite, val url: String, val title: String, val image: String, val intro: String,
    /** « 6 porcji », « Czas przygotowania: 40 minut »… avec les mots du site. */
    val facts: List<String>,
    val ingredients: List<WebSection>, val steps: List<WebSection>,
    val rating: WebRating? = null,
)

/** La page ne ressemble plus à ce que Toque sait lire : le site a changé. */
class SiteChangedException(site: RecipeSite) : Exception("page inattendue : ${site.domain}")

/** Site de recettes que Toque sait chercher et lire. Tout est lu à la demande, page par page, rien d'avance. */
abstract class RecipeSite(val name: String, val domain: String, val home: String) {
    /** Adresse de la page [page] (1 = la première) des résultats de la recherche du site. */
    abstract fun searchUrl(query: String, page: Int): String
    /** Fiches de la page de résultats [root] de [query] ; null si la page n'a pas la forme attendue. */
    protected abstract fun hits(root: HtmlNode, query: String, page: Int): WebHits?
    /** Recette de la page [root], dont [html] est la source (données des scripts comprises). */
    protected abstract fun recipe(root: HtmlNode, html: String, url: String): WebRecipe?

    fun readSearch(html: String, query: String, page: Int): WebHits =
        hits(HtmlNode.parse(html), query, page) ?: throw SiteChangedException(this)

    fun readRecipe(html: String, url: String): WebRecipe =
        recipe(HtmlNode.parse(html), html, url)?.takeIf { it.title.isNotEmpty() && it.ingredients.isNotEmpty() && it.steps.isNotEmpty() }
            ?: throw SiteChangedException(this)

    /** [url] est une page web de ce site (son domaine ou un sous-domaine). */
    fun owns(url: String): Boolean {
        val u = try { URL(url) } catch (_: MalformedURLException) { return false }
        if (u.protocol != "https") return false
        val host = u.host.lowercase().trimEnd('.')
        return host == domain || host.endsWith(".$domain")
    }

    /** Adresse complète d'un lien de recette, ou null s'il mène ailleurs. */
    protected fun page(href: String): String? =
        try { URL(URL(home), href).toString().substringBefore('#') } catch (_: MalformedURLException) { null }?.takeIf { owns(it) }

    protected fun picture(src: String): String =
        try { URL(URL(home), src).toString() } catch (_: MalformedURLException) { "" }.takeIf { it.startsWith("https://") }.orEmpty()

    /** La plus petite image du srcset d'au moins [width] points de large, sinon l'image par défaut. */
    protected fun picture(img: HtmlNode?, width: Int): String {
        val best = img?.attr("srcset").orEmpty().split(", ").mapNotNull { e ->
            val p = e.trim().split(' ')
            p.getOrNull(1)?.removeSuffix("w")?.toIntOrNull()?.let { it to p[0] }
        }.filter { it.first >= width }.minByOrNull { it.first }?.second
        return picture(best ?: img?.attr("src").orEmpty())
    }

    /** Suite de listes, chacune sous un titre éventuel (« wyroznione ») ; un texte sans liste compte comme une ligne. */
    protected fun sections(field: HtmlNode?): List<WebSection> {
        val out = ArrayList<WebSection>()
        var title = ""
        var lines = ArrayList<String>()
        fun close() {
            if (lines.isNotEmpty()) out += WebSection(title, lines)
            lines = ArrayList()
        }
        fun visit(n: HtmlNode) {
            for (ch in n.children) {
                if (ch !is HtmlNode) {
                    HtmlNode.clean(ch as String).takeIf { it.isNotEmpty() }?.let { lines.add(it) }
                } else if (ch.tag == "h2") {
                    // Titre de toute la partie : l'écran a le sien.
                } else if (ch.hasClass("wyroznione") || ch.tag == "h3" || ch.tag == "h4") {
                    close()
                    title = ch.text()
                } else if (ch.tag == "ul" || ch.tag == "ol" || ch.tag == "div") visit(ch)
                else ch.text().takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            }
        }
        if (field != null) visit(field)
        close()
        return out
    }

    protected fun encode(s: String): String = URLEncoder.encode(s.trim(), "UTF-8")
}

/** kwestiasmaku.com : pages Drupal, un champ par partie de la recette. */
object KwestiaSmaku : RecipeSite("Kwestia smaku", "kwestiasmaku.com", "https://www.kwestiasmaku.com/") {
    override fun searchUrl(query: String, page: Int): String =
        "${home}szukaj?search_api_views_fulltext=${encode(query)}" + if (page > 1) "&page=${page - 1}" else ""

    override fun hits(root: HtmlNode, query: String, page: Int): WebHits? {
        val cards = root.all { it.hasClass("node-przepis") && it.hasClass("node-teaser") }
        // Rien trouvé : la page garde son titre, sans aucune fiche.
        if (cards.isEmpty() && root.first { it.tag == "h1" && it.text() == "Wyniki wyszukiwania" } == null) return null
        val hits = cards.mapNotNull { card ->
            val link = card.byClass("field-name-title")?.first { it.tag == "a" } ?: return@mapNotNull null
            WebHit(this, page(link.attr("href")) ?: return@mapNotNull null, link.text(),
                card.byClass("field-name-field-podtytul")?.text().orEmpty(),
                picture(card.first { it.tag == "img" }?.attr("src").orEmpty()), stars(card))
        }
        if (hits.isEmpty() && cards.isNotEmpty()) return null
        return WebHits(hits, root.first { it.tag == "li" && it.hasClass("next") }?.first { it.tag == "a" } != null)
    }

    /** Première note de [n] ; le nombre de voix n'a pas la même classe dans la liste et sur la recette. */
    private fun stars(n: HtmlNode): WebRating? = WebRating.of(
        n.first { it.attr("data-average-stars").isNotEmpty() }?.attr("data-average-stars"),
        n.first { it.hasClass("fivestar_votes_count") || it.hasClass("total-votes") }?.text())

    override fun recipe(root: HtmlNode, html: String, url: String): WebRecipe {
        val steps = ArrayList(sections(root.byClass("field-name-field-przygotowanie")))
        for (g in root.all { it.hasClass("group-wskazowki") }) {
            // Conseils, idées pour servir : après les étapes, sous le titre que leur donne le site.
            var title = ""
            for (n in g.all { it.tag == "h3" || it.hasClass("field") }) {
                if (n.tag == "h3") title = n.text()
                else steps += sections(n).map { if (it.title.isEmpty()) it.copy(title = title) else it }
            }
        }
        return WebRecipe(this, url,
            root.first { it.tag == "h1" && it.hasClass("przepis") }?.text().orEmpty(),
            picture(root.first { it.tag == "img" && it.attr("itemprop") == "image" }?.attr("src").orEmpty()),
            root.byClass("field-name-field-uwagi-wstepne")?.text().orEmpty(),
            listOfNotNull(root.byClass("field-name-field-ilosc-porcji")?.text()?.takeIf { it.isNotEmpty() }),
            sections(root.byClass("field-name-field-skladniki")), steps, stars(root))
    }
}

/** aniagotuje.pl : recettes balisées selon schema.org (itemprop). */
object AniaGotuje : RecipeSite("Ania gotuje", "aniagotuje.pl", "https://aniagotuje.pl/") {
    override fun searchUrl(query: String, page: Int): String =
        home + (if (page > 1) "szukaj/strona/$page" else "szukaj") + "?s=${encode(query)}"

    override fun hits(root: HtmlNode, query: String, page: Int): WebHits? {
        val cards = root.all { it.tag == "article" }
        val hits = cards.mapNotNull { card ->
            val h = card.first { it.tag == "h2" } ?: return@mapNotNull null
            val link = generateSequence(h) { it.parent }.firstOrNull { it.tag == "a" } ?: h.first { it.tag == "a" } ?: return@mapNotNull null
            WebHit(this, page(link.attr("href")) ?: return@mapNotNull null, h.text(), "", picture(card.first { it.tag == "img" }, 360),
                WebRating.of(card.first { it.tag == "a" && it.attr("href").endsWith("#vote") }?.text(), null))
        }
        if (hits.isEmpty() && (cards.isNotEmpty() || "Brak wyników" !in root.text())) return null
        return WebHits(hits, root.first { it.tag == "a" && "/szukaj/strona/${page + 1}?" in it.attr("href") } != null)
    }

    /** La note n'est pas dans le texte de la page, seulement dans les données de son script. */
    private val SCORE = Regex("""\bvotes:(\d+),score:([\d.]+)""")

    override fun recipe(root: HtmlNode, html: String, url: String): WebRecipe {
        val ingredients = root.all { it.hasClass("post-ingredients-group") }.map { g ->
            WebSection(g.byClass("post-ingredients-group-toggle")?.first { it.tag == "strong" }?.text().orEmpty()
                .takeIf { it != "Składniki" }.orEmpty(), // déjà le titre de la liste
                g.all { it.attr("itemprop") == "recipeIngredient" }.map { i ->
                    val qty = i.byClass("ingredient-qty")?.text().orEmpty()
                    val name = i.text { it.hasClass("ingredient-qty") }
                    if (qty.isEmpty()) name else "$name – $qty"
                }.filter { it.isNotEmpty() })
        }.filter { it.lines.isNotEmpty() }
        val steps = root.all { it.attr("itemprop") == "recipeInstructions" }.mapNotNull { s ->
            val body = s.byClass("step-text") ?: return@mapNotNull null
            val paragraphs = body.all { it.tag == "p" || it.tag == "li" }.map { it.text() }.filter { it.isNotEmpty() }
                .ifEmpty { listOf(body.text()).filter { it.isNotEmpty() } }
            WebSection(s.byClass("step-name")?.text().orEmpty(), paragraphs)
        }.filter { it.title.isNotEmpty() || it.lines.isNotEmpty() }
        return WebRecipe(this, url, root.first { it.tag == "h1" }?.text().orEmpty(),
            picture(root.byClass("article-main-img")?.first { it.tag == "img" }, 720),
            root.byClass("article-intro")?.first { it.tag == "p" }?.text().orEmpty(),
            facts(root.byClass("recipe-info")), ingredients, steps,
            SCORE.find(html)?.let { WebRating.of(it.groupValues[2], it.groupValues[1]) })
    }

    /** « <strong>Liczba porcji:</strong> 6 <br> » : une ligne par titre ; valeurs nutritives et régimes laissés sur le site. */
    private fun facts(info: HtmlNode?): List<String> {
        val out = ArrayList<StringBuilder>()
        for (ch in info?.children.orEmpty()) {
            if (ch is HtmlNode && ch.tag == "strong") out += StringBuilder(ch.text()).append(' ')
            else if (ch is String) out.lastOrNull()?.append(ch)
        }
        return out.map { HtmlNode.clean(it) }.filter { !it.endsWith(":") && !it.startsWith("Dieta") }
    }
}

object RecipeSites {
    val ALL: List<RecipeSite> = listOf(KwestiaSmaku, AniaGotuje, DoradcaSmaku, Przepisownia, CentrumRespo, Zmiksowane, TyGotujesz)

    /** Mélange les résultats des sites, un de chacun à tour de rôle, dans l'ordre de chaque site. */
    fun interleave(lists: List<List<WebHit>>): List<WebHit> =
        (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
}
