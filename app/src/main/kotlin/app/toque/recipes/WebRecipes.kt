package app.toque.recipes

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import app.toque.Http
import app.toque.core.web.RecipeSite
import app.toque.core.web.WebHits
import app.toque.core.web.WebRecipe
import app.toque.ui.ImageLoader
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Recettes lues sur Kwestia smaku et Ania gotuje, à la demande : une page de résultats ou une recette
 * à la fois, jamais d'avance. Rien n'entre dans le catalogue de Toque ; seules les dernières pages lues
 * (en mémoire) et les dernières photos (cache d'Android) sont gardées, pour ne pas les redemander aux sites.
 * Les recettes mises en favori, elles, restent sur le robot : voir [WebFavoriteStore].
 */
object WebRecipes {
    private const val MAX_PAGE_BYTES = 3 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    private const val MAX_IMAGES = 200

    /** Remplacés par les essais, qui ne parlent pas au réseau. */
    var fetchPage: (String) -> String = { Http.get(it, maxBytes = MAX_PAGE_BYTES).body }
    var fetchImage: (String) -> ByteArray = { Http.bytes(it, maxBytes = MAX_IMAGE_BYTES) }

    private val pages = Executors.newFixedThreadPool(4) { Thread(it, "toque-web").apply { isDaemon = true } }
    private val images = Executors.newFixedThreadPool(3) {
        Thread(it, "toque-web-images").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val main = Handler(Looper.getMainLooper())
    private val searches = LruCache<String, WebHits>(40)
    private val recipes = LruCache<String, WebRecipe>(30)

    /** Une page de résultats de [site] ; la réponse arrive sur le fil principal. */
    fun search(site: RecipeSite, query: String, page: Int, done: (Result<WebHits>) -> Unit) {
        val url = site.searchUrl(query, page)
        load(searches, url, { site.readSearch(it, query, page) }, done)
    }

    fun recipe(site: RecipeSite, url: String, done: (Result<WebRecipe>) -> Unit) =
        load(recipes, url, { site.readRecipe(it, url) }, done)

    private fun <T : Any> load(cache: LruCache<String, T>, url: String, read: (String) -> T, done: (Result<T>) -> Unit) {
        cache.get(url)?.let { done(Result.success(it)); return }
        pages.execute {
            val r = runCatching { read(fetchPage(url)).also { cache.put(url, it) } }
            main.post { done(r) }
        }
    }

    /** Photo d'un site dans [view] ; la case réutilisée entre-temps pour une autre recette n'est pas touchée. */
    fun image(view: ImageView, url: String, targetWidth: Int) {
        view.setImageDrawable(null)
        view.tag = url
        if (url.isEmpty()) return
        val file = cached(view.context, url)
        val ready = kept(view.context, url).takeIf { it.exists() } ?: file.takeIf { it.exists() }
        if (ready != null) {
            ImageLoader.load(view, ready, targetWidth)
            return
        }
        images.execute {
            if (view.tag != url) return@execute
            try {
                if (!file.exists()) save(file, fetchImage(url))
            } catch (_: Exception) {
                return@execute // la case garde ses initiales
            }
            main.post { if (view.tag == url) ImageLoader.load(view, file, targetWidth) }
        }
    }

    private fun cached(c: Context, url: String) = File(File(c.cacheDir, "web-recipes"), name(url))

    /** Photo d'un favori : dans les fichiers de l'appli, qu'Android et [trim] n'effacent pas. */
    private fun kept(c: Context, url: String) = File(File(c.filesDir, "web-favorites"), name(url))

    private fun save(file: File, bytes: ByteArray) {
        val dir = file.parentFile!!
        dir.mkdirs()
        val tmp = File.createTempFile("photo", ".tmp", dir)
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) tmp.delete()
    }

    /** Garde la photo [url] d'un favori ; sans réseau, elle sera simplement redemandée à l'affichage. */
    fun keepImage(context: Context, url: String) = images.execute {
        try {
            val file = kept(context, url)
            val copy = cached(context, url)
            if (!file.exists()) save(file, if (copy.exists()) copy.readBytes() else fetchImage(url))
        } catch (_: Exception) {
        }
    }

    fun dropImage(context: Context, url: String) = images.execute { kept(context, url).delete() }

    /** Ne garde que les dernières photos. */
    fun trim(context: Context) {
        val dir = File(context.cacheDir, "web-recipes")
        images.execute {
            val files = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
            for (f in files.drop(MAX_IMAGES)) f.delete()
        }
    }

    /** Oublie les pages lues (essais). */
    fun forget() {
        searches.evictAll()
        recipes.evictAll()
    }

    private fun name(url: String): String =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
}
