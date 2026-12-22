package app.toque.core.web

import java.net.MalformedURLException
import java.net.URL

/** Site de recettes à lire dans Toque, tel quel : rien n'en est importé ni adapté au robot. */
class RecipeSite(val name: String, val domain: String, val home: String) {
    /** [url] est une page web de ce site (son domaine ou un sous-domaine) ; tout autre lien n'est pas ouvert. */
    fun owns(url: String): Boolean {
        val u = try { URL(url) } catch (_: MalformedURLException) { return false }
        if (u.protocol != "https" && u.protocol != "http") return false
        val host = u.host.lowercase().trimEnd('.')
        return host == domain || host.endsWith(".$domain")
    }
}

object RecipeSites {
    val ALL = listOf(
        RecipeSite("Kwestia smaku", "kwestiasmaku.com", "https://www.kwestiasmaku.com/"),
        RecipeSite("Ania gotuje", "aniagotuje.pl", "https://aniagotuje.pl/"),
    )
}
