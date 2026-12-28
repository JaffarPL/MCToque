package app.toque.ui.screens

import android.graphics.Color
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.web.WebHit
import app.toque.core.web.WebRecipe
import app.toque.core.web.WebSection
import app.toque.recipes.WebRecipes
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui

/**
 * Une recette d'un site, à lire : photo et ingrédients à gauche, préparation à droite. Aucun réglage du robot.
 * La molette fait défiler la colonne au titre coloré ; son appui passe à l'autre.
 */
class WebRecipeScreen(a: MainActivity, private val hit: WebHit) : Screen(a) {
    override val title = hit.title
    private lateinit var holder: FrameLayout
    private val panes = ArrayList<Pane>()
    private var active = 1

    private class Pane(val heading: TextView, val scroll: ScrollView)

    override fun build(): View {
        holder = FrameLayout(c)
        holder.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(18))
        load()
        return holder
    }

    private fun load() {
        // Favori : gardé sur le robot, il s'ouvre tout de suite et sans réseau.
        a.app.webFavorites.find(hit.url)?.let { show(it.recipe); return }
        message(tr("Chargement…"), retry = false)
        WebRecipes.recipe(hit.site, hit.url) { r ->
            r.fold({ show(it) }, {
                a.app.log.write("web", "${hit.url} : $it")
                message(WebRecipesScreen.reasons(mapOf(hit.site to it)).single(), retry = true)
            })
        }
    }

    private fun message(text: String, retry: Boolean) {
        holder.removeAllViews()
        val box = Ui.vertical(c, Gravity.CENTER)
        box.addView(Ui.text(c, text, 21f, Ui.TEXT2).apply { gravity = Gravity.CENTER }, Ui.lp(Ui.WRAP, Ui.WRAP))
        if (retry) box.addView(Ui.button(c, tr("Réessayer"), Ui.Style.PRIMARY, Icon.Kind.SYNC) { load() }, Ui.lp(Ui.WRAP, Ui.WRAP, t = 18))
        holder.addView(box, Ui.flp())
    }

    private fun show(r: WebRecipe) {
        holder.removeAllViews()
        panes.clear()
        val row = Ui.horizontal(c, Gravity.TOP)

        val left = Ui.vertical(c)
        if (r.image.isNotEmpty()) {
            val image = ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.gradient(Ui.placeholderColors(r.title), 20f)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, Ui.uf(20f))
                }
            }
            left.addView(image, Ui.lp(Ui.MATCH, Ui.u(210), b = 12))
            WebRecipes.image(image, r.image, Ui.u(400))
            image.setOnClickListener { if (image.drawable != null) showPhoto(r.image) }
        }
        // Ania gotuje cache parfois la note de sa page : celle de la liste, sinon.
        (r.rating ?: hit.rating)?.let { left.addView(WebRecipesScreen.rating(c, it), Ui.lp(b = 8)) }
        for (f in r.facts) left.addView(Ui.text(c, f, 17f, Ui.TEXT2), Ui.lp(b = 4))
        val ingredients = heading(tr("Ingrédients"))
        left.addView(ingredients, Ui.lp(t = 8, b = 4))
        r.ingredients.forEachIndexed { i, s ->
            section(left, s, i)
            s.lines.forEachIndexed { n, line ->
                if (n > 0) left.addView(Ui.divider(c))
                left.addView(Ui.text(c, line, 19f, Ui.TEXT).apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 8, b = 8))
            }
        }

        val right = Ui.vertical(c)
        val head = Ui.horizontal(c, Gravity.TOP)
        head.addView(Ui.text(c, r.title, 28f, Ui.TEXT, Ui.MEDIUM), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(14) })
        head.addView(favoriteButton(r))
        right.addView(head)
        if (r.intro.isNotEmpty()) right.addView(Ui.text(c, r.intro, 17f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 8))
        val steps = heading(tr("Préparation"))
        right.addView(steps, Ui.lp(t = 18, b = 4))
        r.steps.forEachIndexed { i, s ->
            section(right, s, i)
            for (line in s.lines) right.addView(Ui.text(c, line, 20f, Ui.TEXT).apply { setLineSpacing(0f, 1.25f) }, Ui.lp(t = 8, b = 8))
        }
        right.addView(Ui.text(c, tr("Source : %s", r.url), 14f, Ui.TEXT3), Ui.lp(t = 18, b = 8))

        row.addView(pane(left, ingredients), LinearLayout.LayoutParams(0, Ui.MATCH, 0.4f).apply { rightMargin = Ui.u(16) })
        row.addView(pane(right, steps), LinearLayout.LayoutParams(0, Ui.MATCH, 0.6f))
        holder.addView(row, Ui.flp())
        paint()
    }

    private fun favoriteButton(r: WebRecipe): View {
        val store = a.app.webFavorites
        val button = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.STAR, height = 60) { }
        val icon = button.getChildAt(0) as Icon
        button.addView(Ui.text(c, tr("Favori"), 18f, Ui.TEXT, Ui.MEDIUM), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.u(8) })
        fun paint() {
            val on = store.find(hit.url) != null
            icon.set(if (on) Icon.Kind.STAR_FILLED else Icon.Kind.STAR)
            icon.color = if (on) Ui.ACCENT_INK else Ui.TEXT
            button.contentDescription = if (on) tr("Retirer des favoris") else tr("Ajouter aux favoris")
        }
        button.setOnClickListener {
            val add = store.find(hit.url) == null
            if (add) store.add(hit, r) else store.remove(hit.url)
            paint()
            a.toast(if (add) tr("Ajoutée aux favoris") else tr("Retirée des favoris"))
        }
        paint()
        return button
    }

    /** Photo entière sur tout l'écran ; un toucher, le retour ou l'appui de la molette la referme. */
    private fun showPhoto(url: String) {
        val big = ImageView(c).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }
        WebRecipes.image(big, url, a.resources.displayMetrics.widthPixels)
        a.showOverlay(big)
        big.layoutParams = Ui.flp()
        big.setOnClickListener { a.closeOverlay() }
        a.overlayKnob = MainActivity.OverlayKnob({ }, { a.closeOverlay() })
    }

    private fun heading(text: String) = Ui.text(c, text, 22f, Ui.TEXT, Ui.MEDIUM)

    private fun section(into: LinearLayout, s: WebSection, index: Int) {
        if (s.title.isNotEmpty()) into.addView(Ui.text(c, s.title, 19f, Ui.ACCENT_INK, Ui.MEDIUM), Ui.lp(t = if (index == 0) 6 else 16, b = 2))
    }

    private fun pane(content: LinearLayout, heading: TextView): View {
        val card = Ui.card(c, 24f)
        card.setPadding(Ui.u(20), Ui.u(16), Ui.u(20), 0)
        val scroll = Ui.scroll(c, content)
        content.setPadding(0, 0, 0, Ui.u(16))
        card.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        panes += Pane(heading, scroll)
        return card
    }

    private fun paint() = panes.forEachIndexed { i, p -> p.heading.setTextColor(if (i == active) Ui.ACCENT_INK else Ui.TEXT) }

    override fun onKnob(delta: Int): Boolean {
        panes.getOrNull(active)?.scroll?.smoothScrollBy(0, delta * Ui.u(120))
        return true
    }

    override fun onKnobPress(): Boolean {
        if (panes.isNotEmpty()) {
            active = 1 - active
            paint()
        }
        return true
    }
}
