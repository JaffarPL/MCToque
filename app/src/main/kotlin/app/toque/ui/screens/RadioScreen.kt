package app.toque.ui.screens

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.radio.RadioStation
import app.toque.radio.Radio
import app.toque.ui.Icon
import app.toque.ui.KnobFocus
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.TouchWatch
import app.toque.ui.Ui

/** Radio Internet : ce qui joue, le volume, et le choix de la station (favoris, les plus écoutées du pays, recherche). */
class RadioScreen(a: MainActivity) : Screen(a) {
    override val title = tr("Radio")
    private val radio: Radio get() = a.app.radio

    private lateinit var nowCard: LinearLayout
    private lateinit var playButton: FrameLayout
    private lateinit var playIcon: Icon
    private lateinit var nameView: TextView
    private lateinit var subView: TextView
    private lateinit var volumeView: TextView
    private lateinit var input: EditText
    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    private var unsubscribe: (() -> Unit)? = null

    /** Réponse de l'annuaire ; null : pas encore demandée, ou en échec ([failed]). */
    private var found: List<RadioStation>? = null
    private var failed = false
    private var query = ""
    /** Numéro de la dernière demande : une réponse plus ancienne arrivée après n'écrase pas la nouvelle. */
    private var request = 0

    private class Row(val station: RadioStation, val view: View, val name: TextView, val star: Icon)
    private val rows = ArrayList<Row>()
    private var shownFavorites: List<RadioStation> = emptyList()
    private val focus by lazy { KnobFocus(view, Slots()) }
    private val runSearch = Runnable { load() }

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(28), Ui.u(8), Ui.u(28), 0)
        root.addView(nowPlaying().also { nowCard = it }, Ui.lp(b = 14))
        root.addView(searchField(), Ui.lp(Ui.MATCH, Ui.u(60), b = 10))
        list = Ui.vertical(c)
        list.setPadding(0, 0, 0, Ui.u(20))
        scroll = Ui.scroll(c, list)
        root.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return TouchWatch(c) { focus.hide() }.apply { addView(root, Ui.flp()) }
    }

    private fun nowPlaying(): LinearLayout {
        val card = Ui.card(c)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.setPadding(Ui.u(18), Ui.u(14), Ui.u(18), Ui.u(14))
        playButton = FrameLayout(c)
        playButton.background = Ui.pressable(Ui.round(Ui.ACCENT, 34f), 34f)
        playIcon = Icon(c, Icon.Kind.PLAY, Ui.ON_ACCENT)
        playButton.addView(playIcon, Ui.flp(Ui.u(32), Ui.u(32), Gravity.CENTER))
        playButton.setOnClickListener { radio.toggle() }
        card.addView(playButton, LinearLayout.LayoutParams(Ui.u(68), Ui.u(68)).apply { rightMargin = Ui.u(18) })
        val col = Ui.vertical(c)
        nameView = Ui.ellipsize(Ui.text(c, "", 24f, Ui.TEXT, Ui.MEDIUM))
        subView = Ui.ellipsize(Ui.text(c, "", 17f, Ui.TEXT2))
        col.addView(nameView)
        col.addView(subView, Ui.lp(t = 6))
        card.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(16) })
        card.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 60) { radio.volume-- }
            .apply { contentDescription = tr("Baisser le volume") })
        val vol = Ui.vertical(c, Gravity.CENTER_HORIZONTAL)
        volumeView = Ui.text(c, "", 26f, Ui.TEXT, Ui.LIGHT)
        vol.addView(volumeView, Ui.lp(Ui.WRAP, Ui.WRAP))
        vol.addView(Ui.text(c, tr("Volume"), 14f, Ui.TEXT2), Ui.lp(Ui.WRAP, Ui.WRAP, t = 2))
        card.addView(vol, Ui.lp(Ui.u(84), Ui.WRAP))
        card.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 60) { radio.volume++ }
            .apply { contentDescription = tr("Monter le volume") })
        return card
    }

    private fun searchField(): View {
        val field = Ui.horizontal(c)
        field.setPadding(Ui.u(22), 0, Ui.u(22), 0)
        field.background = Ui.round(Ui.SURFACE, 30f, Ui.STROKE, 1f)
        field.addView(Icon(c, Icon.Kind.SEARCH, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(12) })
        input = EditText(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(20f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            hint = tr("Chercher une station…")
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c1: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim().orEmpty()
                    view.removeCallbacks(runSearch)
                    view.postDelayed(runSearch, 500)
                }
            })
            setOnEditorActionListener { _, _, _ -> a.hideKeyboard(); true }
        }
        field.addView(input, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        return field
    }

    private fun load() {
        val n = ++request
        found = null
        failed = false
        refreshList()
        radio.search(query) { r ->
            if (n != request) return@search
            found = r
            failed = r == null
            refreshList()
        }
    }

    private fun refreshList() {
        focus.reset()
        list.removeAllViews()
        rows.clear()
        shownFavorites = radio.favorites
        // Une recherche ne montre que ses réponses ; sinon les favoris d'abord.
        val favorites = if (query.isEmpty()) shownFavorites else emptyList()
        if (favorites.isNotEmpty()) {
            section(tr("Favoris"))
            favorites.forEach { row(it) }
        }
        val others = found?.filter { s -> favorites.none { it.id == s.id } }
        if (query.isEmpty()) section(tr("Les plus écoutées"))
        when {
            failed -> {
                message(tr("L'annuaire des radios ne répond pas. Vérifiez le Wi-Fi du robot."))
                list.addView(Ui.button(c, tr("Réessayer"), Ui.Style.SECONDARY, Icon.Kind.SYNC, height = 56, textSize = 18f) { load() },
                    Ui.lp(Ui.WRAP, Ui.WRAP, t = 12))
            }
            others == null -> message(tr("Chargement…"))
            others.isEmpty() -> message(tr("Aucune station trouvée"))
            else -> others.forEach { row(it) }
        }
        refreshNow()
    }

    private fun section(text: String) =
        list.addView(Ui.text(c, text, 16f, Ui.TEXT2, Ui.MEDIUM), Ui.lp(l = 6, t = 10, b = 8))

    private fun message(text: String) = list.addView(Ui.text(c, text, 18f, Ui.TEXT2), Ui.lp(l = 6, t = 10))

    private fun row(s: RadioStation) {
        val r = Ui.horizontal(c)
        r.setPadding(Ui.u(20), 0, Ui.u(6), 0)
        r.minimumHeight = Ui.u(68)
        r.background = Ui.pressable(Ui.round(Ui.SURFACE, 20f, Ui.STROKE, 1f), 20f)
        val col = Ui.vertical(c)
        val name = Ui.ellipsize(Ui.text(c, s.name, 20f, Ui.TEXT, Ui.MEDIUM))
        col.addView(name)
        if (s.details.isNotEmpty()) col.addView(Ui.ellipsize(Ui.text(c, s.details, 15f, Ui.TEXT2)), Ui.lp(t = 4))
        r.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val star = Icon(c, Icon.Kind.STAR, Ui.TEXT2)
        star.setPadding(Ui.u(16), Ui.u(16), Ui.u(16), Ui.u(16))
        star.background = Ui.pressable(Ui.round(0, 30f), 30f)
        star.setOnClickListener { radio.toggleFavorite(s) }
        r.addView(star, LinearLayout.LayoutParams(Ui.u(60), Ui.u(60)))
        r.setOnClickListener {
            a.hideKeyboard()
            radio.play(s)
        }
        list.addView(r, Ui.lp(b = 8))
        rows += Row(s, r, name, star)
    }

    /** La carte du haut et l'état des lignes ; la liste elle-même n'est refaite que si les favoris changent. */
    private fun refreshNow() {
        val s = radio.station
        val on = radio.state != Radio.State.STOPPED
        playIcon.set(if (on) Icon.Kind.PAUSE else Icon.Kind.PLAY)
        playButton.contentDescription = if (on) tr("Mettre la radio en pause") else tr("Écouter la radio")
        Ui.setButtonEnabled(playButton, s != null)
        Ui.setText(nameView, s?.name ?: tr("Choisissez une station"))
        Ui.setText(subView, when {
            s == null -> tr("La radio continue pendant que vous cuisinez.")
            radio.state == Radio.State.CONNECTING -> tr("Connexion…")
            radio.state == Radio.State.PLAYING -> radio.songTitle.ifEmpty { s.details }
            else -> tr("En pause")
        })
        Ui.setText(volumeView, radio.volume.toString())
        for (r in rows) {
            r.name.setTextColor(if (on && r.station.id == s?.id) Ui.ACCENT_INK else Ui.TEXT)
            val fav = radio.isFavorite(r.station)
            r.star.set(if (fav) Icon.Kind.STAR_FILLED else Icon.Kind.STAR)
            r.star.color = if (fav) Ui.ACCENT_INK else Ui.TEXT2
            r.star.contentDescription = if (fav) tr("Retirer des favoris") else tr("Ajouter aux favoris")
        }
    }

    private fun onRadio() {
        if (radio.favorites == shownFavorites || query.isNotEmpty()) {
            shownFavorites = radio.favorites
            refreshNow()
            return
        }
        // Les favoris sont en haut de la liste : elle garde sa place à l'écran.
        val y = scroll.scrollY
        refreshList()
        scroll.post { scroll.scrollTo(0, y) }
    }

    override fun onShow() {
        unsubscribe = radio.listen { onRadio() }
        radio.followTitle(true)
        if (found == null) load() else refreshList()
    }

    override fun onHide() {
        unsubscribe?.invoke()
        unsubscribe = null
        radio.followTitle(false)
        view.removeCallbacks(runSearch)
        focus.hide()
    }

    /** Clavier ouvert : la place va à la liste. */
    override fun onKeyboard(visible: Boolean) {
        nowCard.visibility = if (visible) View.GONE else View.VISIBLE
    }

    override fun onKnob(delta: Int): Boolean {
        focus.turn(delta)
        return true
    }

    override fun onKnobPress(): Boolean {
        focus.press()
        return true
    }

    /** La molette : lecture / pause, puis les stations. */
    private inner class Slots : KnobFocus.Slots {
        override val size: Int get() = rows.size + 1
        override fun start() = if (radio.station != null) 0 else if (rows.isNotEmpty()) 1 else -1
        override fun usable(i: Int) = i > 0 || radio.station != null
        override fun mark(i: Int, on: Boolean) {
            if (i == 0) {
                KnobFocus.frame(playButton, on, 34f, lit = true)
                return
            }
            val v = rows.getOrNull(i - 1)?.view ?: return
            KnobFocus.frame(v, on, 20f)
            if (!on) return
            val top = v.top - Ui.u(8)
            val bottom = v.bottom + Ui.u(8)
            if (top < scroll.scrollY) scroll.smoothScrollTo(0, top)
            else if (bottom > scroll.scrollY + scroll.height) scroll.smoothScrollTo(0, bottom - scroll.height)
        }
        override fun activate(i: Int) {
            if (i == 0) playButton.performClick() else rows[i - 1].view.performClick()
        }
    }
}
