package app.toque.core.web

/**
 * Lecture minimale d'une page HTML, sans dépendance : juste assez pour y retrouver une recette
 * (éléments, attributs, texte). Une page mal fermée ne fait jamais échouer la lecture.
 */
class HtmlNode(val tag: String, val attrs: Map<String, String>, val parent: HtmlNode?) {
    /** Éléments et morceaux de texte ([HtmlNode] ou [String]), dans l'ordre de la page. */
    val children = ArrayList<Any>()

    fun attr(name: String): String = attrs[name].orEmpty()
    fun hasClass(name: String): Boolean = attr("class").split(' ', '\n', '\t').contains(name)

    /** Tous les éléments contenus, à toute profondeur, dans l'ordre de la page. */
    fun all(test: (HtmlNode) -> Boolean): List<HtmlNode> {
        val out = ArrayList<HtmlNode>()
        fun visit(n: HtmlNode) {
            for (ch in n.children) if (ch is HtmlNode) {
                if (test(ch)) out += ch
                visit(ch)
            }
        }
        visit(this)
        return out
    }

    fun first(test: (HtmlNode) -> Boolean): HtmlNode? {
        for (ch in children) if (ch is HtmlNode) {
            if (test(ch)) return ch
            ch.first(test)?.let { return it }
        }
        return null
    }

    fun byClass(name: String): HtmlNode? = first { it.hasClass(name) }
    fun byProp(name: String): HtmlNode? = first { it.attr("itemprop") == name }

    /** Texte affiché, espaces réduits ; les éléments de [skip] sont laissés de côté. */
    fun text(skip: (HtmlNode) -> Boolean = { false }): String {
        val b = StringBuilder()
        fun visit(n: HtmlNode) {
            for (ch in n.children) {
                if (ch is String) b.append(ch)
                else if (ch is HtmlNode && !skip(ch)) {
                    val gap = ch.tag in BLOCKS
                    if (gap) b.append(' ')
                    visit(ch)
                    if (gap) b.append(' ')
                }
            }
        }
        visit(this)
        return clean(b)
    }

    companion object {
        private val BLOCKS = setOf("p", "div", "li", "ul", "ol", "br", "h1", "h2", "h3", "h4", "h5", "h6", "tr", "td", "section")
        private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
        private val RAW = setOf("script", "style", "noscript", "textarea", "svg", "iframe")
        /** Au-delà, les éléments sont rattachés au même parent : une page piégée n'épuise pas la pile. */
        private const val MAX_DEPTH = 200

        fun clean(s: CharSequence): String = s.replace(Regex("[\\s\\u00A0]+"), " ").trim()

        fun parse(html: String): HtmlNode {
            val root = HtmlNode("", emptyMap(), null)
            var cur = root
            var depth = 0
            var i = 0
            val n = html.length
            while (i < n) {
                val lt = html.indexOf('<', i)
                if (lt < 0) {
                    cur.children += unescape(html.substring(i))
                    break
                }
                if (lt > i) cur.children += unescape(html.substring(i, lt))
                if (html.startsWith("<!--", lt)) {
                    val e = html.indexOf("-->", lt + 4)
                    i = if (e < 0) n else e + 3
                    continue
                }
                val next = html.getOrNull(lt + 1)
                if (next == null || !(next.isLetter() || next == '/' || next == '!' || next == '?')) {
                    cur.children += "<"
                    i = lt + 1
                    continue
                }
                val end = tagEnd(html, lt + 1)
                val body = html.substring(lt + 1, end)
                i = minOf(n, end + 1)
                if (next == '!' || next == '?') continue
                if (next == '/') {
                    val name = body.substring(1).trim().lowercase()
                    // Remonte jusqu'à l'élément fermé ; une fermeture orpheline est ignorée.
                    var p: HtmlNode? = cur
                    var up = 0
                    while (p != null && p.tag != name) { p = p.parent; up++ }
                    if (p?.parent != null) {
                        cur = p.parent!!
                        depth -= up + 1
                    }
                    continue
                }
                val name = body.takeWhile { !it.isWhitespace() && it != '/' }.lowercase()
                if (name in RAW) {
                    val close = if (body.endsWith("/")) i else html.indexOf("</$name", i, ignoreCase = true)
                    i = if (close < 0) n else if (close == i && body.endsWith("/")) i else tagEnd(html, close) + 1
                    continue
                }
                // <li> et <p> dont la fermeture est omise.
                if ((name == "li" || name == "p") && cur.tag == name && cur.parent != null) {
                    cur = cur.parent!!
                    depth--
                }
                val node = HtmlNode(name, attributes(body.substring(name.length)), cur)
                cur.children += node
                if (name !in VOID && !body.endsWith("/") && depth < MAX_DEPTH) {
                    cur = node
                    depth++
                }
            }
            return root
        }

        /** Position du « > » qui ferme la balise, sans s'arrêter à ceux des attributs entre guillemets. */
        private fun tagEnd(s: String, from: Int): Int {
            var quote = ' '
            var i = from
            while (i < s.length) {
                val ch = s[i]
                if (quote != ' ') { if (ch == quote) quote = ' ' }
                else if ((ch == '"' || ch == '\'') && s[i - 1] == '=') quote = ch
                else if (ch == '>') return i
                i++
            }
            return s.length
        }

        private val ATTR = Regex("""([^\s=/"']+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?""")

        private fun attributes(s: String): Map<String, String> {
            if (s.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (m in ATTR.findAll(s)) {
                val v = m.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
                out.getOrPut(m.groupValues[1].lowercase()) { unescape(v) }
            }
            return out
        }

        private val ENTITY = Regex("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z][a-zA-Z0-9]{1,7});")
        private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
            "ndash" to "–", "mdash" to "—", "hellip" to "…", "deg" to "°", "frac12" to "½", "frac14" to "¼", "frac34" to "¾",
            "times" to "×", "oacute" to "ó", "Oacute" to "Ó", "eacute" to "é", "egrave" to "è", "agrave" to "à", "ecirc" to "ê",
            "ccedil" to "ç", "uuml" to "ü", "ouml" to "ö", "auml" to "ä", "bdquo" to "„", "rdquo" to "”", "ldquo" to "“",
            "rsquo" to "’", "lsquo" to "‘", "laquo" to "«", "raquo" to "»", "bull" to "•", "middot" to "·", "shy" to "")

        fun unescape(s: String): String {
            if ('&' !in s) return s
            return ENTITY.replace(s) { m ->
                val e = m.groupValues[1]
                val code = when {
                    e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)
                    e.startsWith("#") -> e.substring(1).toIntOrNull()
                    else -> return@replace NAMED[e] ?: m.value
                }
                if (code != null && Character.isValidCodePoint(code) && code > 0) String(Character.toChars(code)) else m.value
            }
        }
    }
}
