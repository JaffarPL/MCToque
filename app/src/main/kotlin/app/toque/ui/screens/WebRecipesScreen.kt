package app.toque.ui.screens

import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.web.RecipeSite
import app.toque.core.web.RecipeSites
import app.toque.core.web.SiteChangedException
import app.toque.core.web.WebHit
import app.toque.core.web.WebHits
import app.toque.core.web.WebRating
import app.toque.recipes.WebRecipes
import app.toque.ui.Icon
import app.toque.ui.KnobFocus
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Stars
import app.toque.ui.TouchWatch
import app.toque.ui.Ui

/**
 * Recherche dans les recettes des sites de [RecipeSites], avec les écrans de Toque. Les sites ne
 * sont interrogés que quand on lance une recherche (touche Rechercher, idée) ou qu'on arrive au bout de la liste.
 */
class WebRecipesScreen(a: MainActivity) : Screen(a) {
    override val title = tr("Recettes du web")

    private lateinit var input: EditText
    private lateinit var clear: View
    private lateinit var filters: HorizontalScrollView
    private lateinit var chips: LinearLayout
    private lateinit var grid: GridView
    private lateinit var notice: TextView
    private lateinit var empty: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var retry: View
    private lateinit var ideas: LinearLayout
    private val siteChips = ArrayList<View>()
    private val ideaChips = ArrayList<View>()
    private val adapter = Adapter()
    private val knob by lazy { KnobFocus(view, SearchKnob()) }
    private var framed = -1

    /** Site choisi, ou null : tous. */
    private var only: RecipeSite? = null
    private var query = ""
    private var hits: List<WebHit> = emptyList()
    /** Recherche en cours : une réponse d'une recherche plus ancienne est ignorée. */
    private var generation = 0
    private var loading = false
    /** Prochaine page à demander à chaque site qui en a encore. */
    private val next = LinkedHashMap<RecipeSite, Int>()
    private val failures = LinkedHashMap<RecipeSite, Throwable>()

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), 0)
        // La page reprend le focus rendu par le champ : la molette revient alors à la liste.
        root.isFocusableInTouchMode = true
        root.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS

        val field = Ui.horizontal(c)
        field.setPadding(Ui.u(20), 0, Ui.u(10), 0)
        field.background = Ui.round(Ui.SURFACE, 32f, Ui.STROKE, 1f)
        field.addView(Icon(c, Icon.Kind.SEARCH, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(12) })
        input = EditText(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(21f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            hint = tr("Rechercher une recette…")
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setOnEditorActionListener { _, _, _ -> submit(text.toString()); true }
        }
        field.addView(input, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        clear = Icon(c, Icon.Kind.CLOSE, Ui.TEXT2).apply {
            setPadding(Ui.u(12), Ui.u(12), Ui.u(12), Ui.u(12))
            contentDescription = tr("Effacer")
            setOnClickListener { reset() }
        }
        field.addView(clear, LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
        val bar = Ui.horizontal(c)
        bar.addView(field, LinearLayout.LayoutParams(0, Ui.u(60), 1f).apply { rightMargin = Ui.u(12) })
        bar.addView(Ui.button(c, tr("Rechercher"), Ui.Style.PRIMARY, height = 60, textSize = 18f) { submit(input.text.toString()) })
        root.addView(bar)

        // Plus de sites que la largeur de l'écran : la rangée glisse, et un site coupé au bord le montre.
        chips = Ui.horizontal(c)
        filters = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(chips)
        }
        root.addView(filters, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10, b = 10))
        notice = Ui.ellipsize(Ui.text(c, "", 15f, Ui.WARN), 2)
        root.addView(notice, Ui.lp(b = 8))

        val body = FrameLayout(c)
        grid = GridView(c).apply {
            numColumns = COLUMNS
            horizontalSpacing = Ui.u(14)
            verticalSpacing = Ui.u(14)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, Ui.u(20))
            clipToPadding = false
            adapter = this@WebRecipesScreen.adapter
            setOnItemClickListener { _, _, pos, _ -> open(pos) }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(v: AbsListView?, state: Int) {
                    if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) leaveField()
                }
                override fun onScroll(v: AbsListView?, first: Int, visible: Int, total: Int) {
                    // La suite seulement quand on a fait défiler jusqu'au bout.
                    if (first > 0 && first + visible >= total) loadMore()
                }
            })
        }
        body.addView(grid, Ui.flp())
        empty = Ui.vertical(c, Gravity.CENTER)
        empty.addView(Icon(c, Icon.Kind.GLOBE, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(60), Ui.u(60)))
        emptyText = Ui.text(c, "", 21f, Ui.TEXT2).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }
        empty.addView(emptyText, Ui.lp(Ui.u(720), Ui.WRAP, t = 14))
        retry = Ui.button(c, tr("Réessayer"), Ui.Style.PRIMARY, Icon.Kind.SYNC) { submit(query) }
        empty.addView(retry, Ui.lp(Ui.WRAP, Ui.WRAP, t = 18))
        ideas = Ui.horizontal(c, Gravity.CENTER)
        for (idea in IDEAS) {
            val v = Ui.toggleChip(c, idea, false) { input.setText(idea); submit(idea) }
            ideaChips += v
            ideas.addView(v, Ui.lp(Ui.WRAP, Ui.WRAP, l = 5, r = 5))
        }
        empty.addView(ideas, Ui.lp(Ui.WRAP, Ui.WRAP, t = 22))
        body.addView(empty, Ui.flp())
        root.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        buildChips()
        refresh()
        WebRecipes.trim(c)
        return TouchWatch(c) { knob.hide() }.apply { addView(root, Ui.flp()) }
    }

    private fun buildChips() {
        chips.removeAllViews()
        siteChips.clear()
        for (site in listOf<RecipeSite?>(null) + RecipeSites.ALL) {
            val v = Ui.toggleChip(c, site?.name ?: tr("Toutes"), only === site) { choose(site) }
            siteChips += v
            chips.addView(v, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        }
    }

    private fun choose(site: RecipeSite?) {
        if (only === site) return
        only = site
        buildChips()
        if (query.isNotEmpty()) submit(query)
    }

    private fun leaveField() {
        a.hideKeyboard()
        if (input.hasFocus()) input.clearFocus()
    }

    private fun reset() {
        input.setText("")
        query = ""
        generation++
        loading = false
        hits = emptyList()
        next.clear()
        failures.clear()
        refresh()
    }

    private fun submit(text: String) {
        leaveField()
        val q = text.trim()
        if (q.isEmpty()) return
        query = q
        generation++
        loading = false
        hits = emptyList()
        failures.clear()
        next.clear()
        for (s in RecipeSites.ALL) if (only == null || only === s) next[s] = 1
        knob.reset()
        framed = -1
        loadMore()
        grid.setSelection(0)
    }

    /**
     * Une page de plus à chaque site qui en a encore. Les réponses arrivées dans les [WAIT_MS] sont mêlées ;
     * un site plus lent s'ajoute au bout, sans retenir les autres ni bouger la liste sous le doigt.
     */
    private fun loadMore() {
        if (loading || next.isEmpty()) return
        loading = true
        val gen = generation
        val asked = LinkedHashMap(next)
        val answers = LinkedHashMap<RecipeSite, Result<WebHits>>()
        var left = asked.size
        var waiting = true
        fun show() {
            if (gen != generation) return
            for ((s, r) in answers) {
                val ok = r.getOrNull()
                if (ok != null && ok.more) next[s] = asked.getValue(s) + 1 else next.remove(s)
                r.exceptionOrNull()?.let {
                    failures[s] = it
                    a.app.log.write("web", "${s.domain} : $it")
                }
            }
            val fresh = RecipeSites.interleave(asked.keys.mapNotNull { answers[it]?.getOrNull()?.hits })
            answers.clear()
            hits = (hits + fresh).distinctBy { it.url }
            loading = left > 0
            refresh()
        }
        refresh()
        view.postDelayed({ waiting = false; if (left > 0) show() }, WAIT_MS)
        for ((site, page) in asked) WebRecipes.search(site, query, page) { r ->
            answers[site] = r
            left--
            if (left == 0 || !waiting) show()
        }
    }

    private fun refresh() {
        adapter.notifyDataSetChanged()
        clear.visibility = if (query.isEmpty() && input.text.isEmpty()) View.INVISIBLE else View.VISIBLE
        val allFailed = hits.isEmpty() && failures.isNotEmpty()
        notice.text = if (allFailed) "" else if (loading && hits.isNotEmpty()) tr("Recherche…")
            else reasons(failures).joinToString(" ")
        notice.visibility = if (notice.text.isEmpty()) View.GONE else View.VISIBLE
        notice.setTextColor(if (loading) Ui.TEXT2 else Ui.WARN)
        empty.visibility = if (hits.isEmpty()) View.VISIBLE else View.GONE
        ideas.visibility = if (query.isEmpty()) View.VISIBLE else View.GONE
        retry.visibility = if (allFailed && !loading) View.VISIBLE else View.GONE
        emptyText.text = when {
            query.isEmpty() -> tr("Cherchez un plat ou un ingrédient, en polonais.")
            loading -> tr("Recherche…")
            allFailed -> reasons(failures).joinToString("\n")
            else -> tr("Aucune recette pour « %s ».", query)
        }
    }

    private fun open(pos: Int) {
        val hit = hits.getOrNull(pos) ?: return
        leaveField()
        a.push(WebRecipeScreen(a, hit))
    }

    override fun onKeyboard(visible: Boolean) {
        // Clavier ouvert : les idées et les sites laissent la place au champ et au message.
        filters.visibility = if (visible) View.GONE else View.VISIBLE
    }

    /** Retour d'une recette : son étoile a pu changer. */
    override fun onShow() = adapter.notifyDataSetChanged()

    override fun onHide() = knob.hide()

    // ------------------------------------------------------------------ molette

    /** Les idées (avant une recherche), les sites, puis les recettes. */
    private inner class SearchKnob : KnobFocus.Slots {
        private val top: List<View> get() = siteChips + ideaChips
        override val size: Int get() = siteChips.size + ideaChips.size + hits.size
        override fun start(): Int = if (hits.isNotEmpty()) top.size + grid.firstVisiblePosition else if (query.isEmpty()) siteChips.size else 0
        override fun usable(i: Int): Boolean = i in siteChips.indices || i >= top.size || query.isEmpty()
        override fun mark(i: Int, on: Boolean) {
            val v = top.getOrNull(i)
            if (v != null) {
                if (on && i in siteChips.indices) filters.smoothScrollTo(v.left - Ui.u(60), 0)
                KnobFocus.frame(v, on, 40f, lit = i in siteChips.indices && RecipeSites.ALL.getOrNull(i - 1) === only)
                return
            }
            framed = if (on) i - top.size else -1
            if (on) {
                if (framed < grid.firstVisiblePosition || framed > grid.lastVisiblePosition || !whole(framed)) grid.setSelection(framed)
                if (framed >= hits.size - COLUMNS) loadMore()
            }
            for (k in 0 until grid.childCount) KnobFocus.frame(grid.getChildAt(k), grid.firstVisiblePosition + k == framed, 22f)
        }
        override fun activate(i: Int) {
            val v = top.getOrNull(i)
            if (v != null) v.performClick() else open(i - top.size)
        }
        private fun whole(pos: Int): Boolean {
            val v = grid.getChildAt(pos - grid.firstVisiblePosition) ?: return false
            return v.top >= 0 && v.bottom <= grid.height
        }
    }

    override fun onKnob(delta: Int): Boolean {
        knob.turn(delta)
        return true
    }

    override fun onKnobPress(): Boolean {
        knob.press()
        return true
    }

    // ------------------------------------------------------------------ cases

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = hits.size
        override fun getItem(position: Int) = hits[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val h = convertView?.tag as? Holder ?: Holder()
            h.bind(hits[position])
            KnobFocus.frame(h.root, position == framed, 22f)
            return h.root
        }
    }

    private inner class Holder {
        val root = Ui.vertical(c)
        private val image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val initials = Ui.text(c, "", 44f, if (Ui.light) 0x551A2332 else 0x55FFFFFF, Ui.THIN)
        private val name = Ui.ellipsize(Ui.text(c, "", 18f, Ui.TEXT, Ui.MEDIUM), 2)
        private val site = Ui.ellipsize(Ui.text(c, "", 15f, Ui.TEXT2))
        private val stars = Stars(c, Ui.u(15))
        private val score = Ui.text(c, "", 15f, Ui.TEXT2)
        private val rating = Ui.horizontal(c)
        private val favorite = Icon(c, Icon.Kind.STAR_FILLED, Ui.ACCENT)
        private val back = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0, 0))

        init {
            root.tag = this
            root.background = Ui.round(Ui.SURFACE, 22f)
            root.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, Ui.u(256))
            val box = FrameLayout(c)
            box.background = back
            box.clipToOutline = true
            box.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height + Ui.u(22), Ui.uf(22f))
            }
            box.addView(initials, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
            box.addView(image, Ui.flp())
            box.addView(favorite, Ui.flp(Ui.u(26), Ui.u(26), Gravity.TOP or Gravity.END).apply { setMargins(0, Ui.u(10), Ui.u(10), 0) })
            root.addView(box, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(128)))
            root.addView(name, Ui.lp(l = 14, t = 10, r = 12))
            root.addView(site, Ui.lp(l = 14, t = 4, r = 12))
            rating.addView(stars, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
            rating.addView(score)
            root.addView(rating, Ui.lp(l = 14, t = 4, r = 12))
        }

        fun bind(h: WebHit) {
            name.text = h.title
            site.text = h.site.name
            favorite.visibility = if (a.app.webFavorites.find(h.url) != null) View.VISIBLE else View.GONE
            rating.visibility = if (h.rating == null) View.GONE else View.VISIBLE
            h.rating?.let {
                stars.value = it.value
                score.text = if (it.votes > 0) "${number(it)} (${it.votes})" else number(it)
            }
            initials.text = Ui.initials(h.title)
            back.colors = Ui.placeholderColors(h.title)
            WebRecipes.image(image, h.image, Ui.u(260))
        }
    }

    companion object {
        private const val COLUMNS = 4
        private const val WAIT_MS = 2_500L
        /** Les sites sont en polonais : ces mots partent tels quels dans leur recherche. */
        private val IDEAS = listOf("zupa", "pierogi", "kurczak", "makaron", "naleśniki", "sernik", "chleb")

        private fun number(r: WebRating): String = String.format(I18n.locale, "%.1f", r.value)

        /** Étoiles et note, pour la page d'une recette. */
        fun rating(c: Context, r: WebRating): View = Ui.horizontal(c).apply {
            addView(Stars(c, Ui.u(22)).apply { value = r.value }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
            addView(Ui.text(c, if (r.votes > 0) tr("%s/5 · %d notes", number(r), r.votes) else "${number(r)}/5", 17f, Ui.TEXT))
        }

        /** Pourquoi des sites n'ont rien rendu : une phrase par raison, avec les sites qu'elle touche. */
        fun reasons(failures: Map<RecipeSite, Throwable>): List<String> {
            val (changed, silent) = failures.keys.partition { failures[it] is SiteChangedException }
            return listOfNotNull(
                silent.takeIf { it.isNotEmpty() }?.let { l -> tr("Pas de réponse : %s. Vérifiez le Wi-Fi du robot.", l.joinToString { it.name }) },
                changed.takeIf { it.isNotEmpty() }?.let { l -> tr("Pages changées : %s. Toque ne sait plus les lire.", l.joinToString { it.name }) })
        }
    }
}
