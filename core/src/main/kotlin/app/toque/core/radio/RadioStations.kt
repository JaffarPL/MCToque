package app.toque.core.radio

import app.toque.core.json.Json
import app.toque.core.json.int
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.json.str
import java.net.URLEncoder

/** Une station de radio Internet : [url] est l'adresse directe du flux (pas une liste de lecture). */
data class RadioStation(val id: String, val name: String, val url: String, val codec: String = "", val bitrate: Int = 0, val tags: String = "") {
    /** « MP3 · 128 kb/s · pop, rock » */
    val details: String get() = listOfNotNull(
        codec.ifBlank { null },
        if (bitrate > 0) "$bitrate kb/s" else null,
        tags.ifBlank { null },
    ).joinToString(" · ")
}

/**
 * L'annuaire libre Radio Browser (radio-browser.info), sans compte : il vérifie lui-même les adresses des
 * stations, qui changent souvent ; Toque n'en garde donc aucune dans son code.
 */
object RadioStations {
    /** Serveurs de l'annuaire, essayés dans l'ordre jusqu'au premier qui répond. */
    val SERVERS = listOf("https://all.api.radio-browser.info", "https://de1.api.radio-browser.info", "https://fi1.api.radio-browser.info")
    const val LIMIT = 60

    /** Ce que le lecteur d'Android 6 sait lire. */
    private val CODECS = setOf("MP3", "AAC", "AAC+", "OGG")

    /** Stations dont le nom contient [query], de tous les pays ; sans texte, les plus écoutées de [country] (code ISO, vide : monde). */
    fun searchPath(query: String, country: String): String {
        val q = query.trim()
        val filter = when {
            q.isNotEmpty() -> "name=" + URLEncoder.encode(q, "UTF-8") + "&"
            country.isNotEmpty() -> "countrycode=$country&"
            else -> ""
        }
        return "/json/stations/search?${filter}hidebroken=true&order=clickcount&reverse=true&limit=$LIMIT"
    }

    /** Signale une écoute à l'annuaire, qui classe les stations d'après elles (ce qu'il demande aux applis). */
    fun clickPath(id: String): String = "/json/url/" + URLEncoder.encode(id, "UTF-8")

    /** Réponse de l'annuaire ; les stations illisibles par le robot et les doublons d'adresse sont écartés. */
    fun parse(json: String): List<RadioStation> = Json.parse(json).list().mapNotNull { item ->
        val o = item.obj()
        val url = (o.str("url_resolved")?.ifBlank { null } ?: o.str("url")).orEmpty().trim()
        val name = o.str("name").orEmpty().replace(Regex("\\s+"), " ").trim()
        val codec = o.str("codec").orEmpty().uppercase()
        val hls = o.int("hls") == 1
        if (name.isEmpty() || !isStream(url) || !(hls || codec in CODECS)) return@mapNotNull null
        val tags = o.str("tags").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(", ")
        RadioStation(o.str("stationuuid").orEmpty().ifBlank { url }, name, url, if (codec in CODECS) codec else "", o.int("bitrate") ?: 0, tags)
    }.distinctBy { it.url }

    private fun isStream(url: String) = url.startsWith("http://") || url.startsWith("https://")

    /** Stations gardées dans les réglages (favoris, dernière écoutée). */
    fun encode(stations: List<RadioStation>): String = Json.write(stations.map {
        linkedMapOf("id" to it.id, "name" to it.name, "url" to it.url, "codec" to it.codec, "bitrate" to it.bitrate, "tags" to it.tags)
    })

    fun decode(json: String): List<RadioStation> = try {
        if (json.isBlank()) emptyList() else Json.parse(json).list().map { it.obj() }.mapNotNull { o ->
            val url = o.str("url").orEmpty()
            if (!isStream(url)) null
            else RadioStation(o.str("id") ?: url, o.str("name").orEmpty(), url, o.str("codec").orEmpty(), o.int("bitrate") ?: 0, o.str("tags").orEmpty())
        }
    } catch (_: Json.ParseException) {
        emptyList()
    }

    private val ZONES = mapOf(
        "Europe/Warsaw" to "PL", "Europe/Paris" to "FR", "Europe/Berlin" to "DE", "Europe/Busingen" to "DE", "Europe/Madrid" to "ES",
        "Atlantic/Canary" to "ES", "Europe/Rome" to "IT", "Europe/Lisbon" to "PT", "Atlantic/Madeira" to "PT", "Europe/Kiev" to "UA",
        "Europe/Kyiv" to "UA", "Europe/London" to "GB", "Europe/Dublin" to "IE", "Europe/Brussels" to "BE", "Europe/Luxembourg" to "LU",
        "Europe/Zurich" to "CH", "Europe/Vienna" to "AT", "Europe/Amsterdam" to "NL", "Europe/Prague" to "CZ", "Europe/Bratislava" to "SK",
    )
    private val LANGUAGES = mapOf("pl" to "PL", "fr" to "FR", "de" to "DE", "es" to "ES", "ca" to "ES", "it" to "IT", "pt" to "PT", "uk" to "UA")

    /** Pays dont on propose les stations : celui du fuseau horaire du robot, sinon celui de la langue ; vide s'il est inconnu. */
    fun country(zone: String, language: String): String = ZONES[zone] ?: LANGUAGES[language.substringBefore('-').lowercase()].orEmpty()
}
