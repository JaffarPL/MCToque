package app.toque.recipes

import android.content.Context
import android.util.AtomicFile
import app.toque.Logbook
import app.toque.core.web.WebFavorite
import app.toque.core.web.WebFavorites
import app.toque.core.web.WebHit
import app.toque.core.web.WebRecipe
import java.io.File
import java.util.concurrent.Executors

/**
 * Recettes du web mises en favori : la recette entière et sa photo restent sur le robot, dans les fichiers
 * de l'appli. S'emploie sur le fil principal ; [all] se lit de partout.
 */
class WebFavoriteStore(private val context: Context, private val log: Logbook) {
    private val path = File(context.filesDir, "web-favorites.json")
    private val disk = Executors.newSingleThreadExecutor { Thread(it, "toque-web-favoris").apply { isDaemon = true } }

    @Volatile var all: List<WebFavorite> = read()
        private set

    fun find(url: String): WebFavorite? = all.firstOrNull { it.url == url }

    fun add(hit: WebHit, recipe: WebRecipe) {
        val f = WebFavorites.of(hit, recipe)
        all = all.filter { it.url != f.url } + f
        for (photo in photos(f)) WebRecipes.keepImage(context, photo)
        write()
    }

    fun remove(url: String) {
        val f = find(url) ?: return
        all = all - f
        val used = all.flatMapTo(HashSet()) { photos(it) }
        for (photo in photos(f) - used) WebRecipes.dropImage(context, photo)
        write()
    }

    private fun photos(f: WebFavorite): Set<String> = setOf(f.hit.image, f.recipe.image).filterTo(HashSet()) { it.isNotEmpty() }

    private fun read(): List<WebFavorite> = try {
        val file = AtomicFile(path)
        // AtomicFile reprend de lui-même la copie d'avant si une écriture a été coupée.
        WebFavorites.decode(String(file.readFully(), Charsets.UTF_8))
    } catch (_: java.io.FileNotFoundException) {
        emptyList()
    } catch (e: Exception) {
        // Fichier abîmé : mis de côté, pour que le prochain favori ne l'écrase pas.
        log.write("web", "favoris illisibles : $e")
        path.renameTo(File(path.path + ".abime"))
        emptyList()
    }

    private fun write() {
        val list = all
        disk.execute {
            val file = AtomicFile(path)
            try {
                val out = file.startWrite()
                try {
                    out.write(WebFavorites.encode(list).toByteArray(Charsets.UTF_8))
                    file.finishWrite(out)
                } catch (e: Exception) {
                    file.failWrite(out)
                    throw e
                }
            } catch (e: Exception) {
                log.write("web", "favoris non enregistrés : $e")
            }
        }
    }
}
