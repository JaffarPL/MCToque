package app.toque.radio

import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import app.toque.Http
import app.toque.ToqueApp
import app.toque.core.i18n.I18n
import app.toque.core.radio.AudioFrames
import app.toque.core.radio.IcyTitle
import app.toque.core.radio.RadioStation
import app.toque.core.radio.RadioStations
import app.toque.ui.Sounds
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone
import java.util.concurrent.Executors

/** Lit un flux ; [release] peut être appelé à tout moment et rend la main aussitôt. */
interface StreamPlayer {
    fun setVolume(v: Float)
    fun release()

    interface Events {
        fun playing()
        fun buffering()
        /** Erreur, ou fin du flux (une radio ne finit pas : la connexion est tombée). */
        fun lost()
    }
}

/**
 * Radio Internet du processus de l'interface : elle continue d'un écran à l'autre et pendant la veille, et ne
 * touche jamais la machine. À utiliser depuis le fil principal.
 *
 * « Pause » coupe le flux : c'est du direct, « lecture » s'y reconnecte.
 */
class Radio(private val app: ToqueApp) {
    enum class State { STOPPED, CONNECTING, PLAYING }

    private val main = Handler(Looper.getMainLooper())
    /** Plusieurs fils : un serveur muet ne retient ni la recherche ni le titre suivants. */
    private val net = Executors.newCachedThreadPool { r -> Thread(r, "toque-radio").apply { isDaemon = true } }
    private val listeners = ArrayList<() -> Unit>()
    private var player: StreamPlayer? = null
    private var tries = 0
    private var ducked = false

    /** Essais : lecteur et annuaire de remplacement. */
    var newPlayer: (String, Float, StreamPlayer.Events) -> StreamPlayer = { url, volume, events ->
        // HLS (listes .m3u8) : le lecteur d'Android sait le lire tel quel. Sinon le flux est décodé ici : le lecteur
        // d'Android 6 du robot met plus de 20 s à en reconnaître le format avant de jouer (voir DecodingStreamPlayer).
        // OGG : pas découpé ici, il reste aussi au lecteur d'Android.
        if (isHls(url) || station?.codec == "OGG") AndroidStreamPlayer(url, volume, events)
        else DecodingStreamPlayer(url, AudioFrames.codecForName(station?.codec.orEmpty()), volume, events)
    }
    var fetch: (String) -> String = { url -> Http.get(url, timeoutMs = 10_000).body }

    var state = State.STOPPED
        private set

    /** Dernière station choisie, gardée d'un démarrage à l'autre ; null tant qu'aucune ne l'a été. */
    var station: RadioStation? = RadioStations.decode(app.prefs.radioStation).firstOrNull()
        private set

    var favorites: List<RadioStation> = RadioStations.decode(app.prefs.radioFavorites)
        private set

    /** Volume de la radio seule, de 1 à [MAX_VOLUME] : les sonneries de Toque gardent le leur. */
    var volume: Int = app.prefs.radioVolume.coerceIn(1, MAX_VOLUME)
        set(v) {
            field = v.coerceIn(1, MAX_VOLUME)
            app.prefs.radioVolume = field
            player?.setVolume(gain())
            notifyListeners()
        }

    /** Morceau en cours, quand la station le donne ; relevé seulement tant que l'écran Radio est ouvert ([followTitle]). */
    var songTitle = ""
        private set

    /** La station ne répond plus, après plusieurs essais. */
    var onFailed: ((RadioStation) -> Unit)? = null

    init {
        Sounds.onSound = { ms -> main.post { duck(ms) } }
    }

    fun listen(l: () -> Unit): () -> Unit {
        listeners += l
        return { listeners -= l }
    }

    private fun notifyListeners() {
        for (l in ArrayList(listeners)) l()
    }

    fun play(s: RadioStation) {
        station = s
        app.prefs.radioStation = RadioStations.encode(listOf(s))
        tries = 0
        open()
        ask(RadioStations.clickPath(s.id)) { }
    }

    /** Bouton lecture / pause. */
    fun toggle() {
        if (state != State.STOPPED) stop() else station?.let { play(it) }
    }

    fun stop() {
        close()
        state = State.STOPPED
        notifyListeners()
    }

    fun isFavorite(s: RadioStation) = favorites.any { it.id == s.id }

    fun toggleFavorite(s: RadioStation) {
        favorites = if (isFavorite(s)) favorites.filter { it.id != s.id } else favorites + s
        app.prefs.radioFavorites = RadioStations.encode(favorites)
        notifyListeners()
    }

    private fun open() {
        close()
        val s = station ?: return
        state = State.CONNECTING
        main.postDelayed(watchdog, CONNECT_MS)
        val events = object : StreamPlayer.Events {
            /** Le lecteur de cette connexion : les évènements tardifs d'un lecteur déjà fermé ne comptent plus. */
            var self: StreamPlayer? = null
            private fun ifCurrent(f: () -> Unit) {
                main.post { if (self != null && player === self) f() }
            }

            override fun playing() = ifCurrent {
                main.removeCallbacks(watchdog)
                main.postDelayed(steady, STEADY_MS)
                state = State.PLAYING
                notifyListeners()
            }

            override fun buffering() = ifCurrent {
                if (state != State.PLAYING) return@ifCurrent
                state = State.CONNECTING
                main.removeCallbacks(steady)
                main.postDelayed(watchdog, CONNECT_MS)
                notifyListeners()
            }

            override fun lost() = ifCurrent { retry() }
        }
        events.self = newPlayer(s.url, gain(), events).also { player = it }
        notifyListeners()
    }

    private fun close() {
        main.removeCallbacks(watchdog)
        main.removeCallbacks(steady)
        main.removeCallbacks(reopen)
        player?.release()
        player = null
        songTitle = ""
    }

    private val watchdog = Runnable { retry() }
    private val reopen = Runnable { open() }
    /** Le flux tient depuis un moment : une coupure plus tard aura droit à tous ses essais. */
    private val steady = Runnable { tries = 0 }

    private fun retry() {
        close()
        if (tries >= RETRY_MS.size) {
            stop()
            station?.let { onFailed?.invoke(it) }
            return
        }
        state = State.CONNECTING
        main.postDelayed(reopen, RETRY_MS[tries++])
        notifyListeners()
    }

    // ------------------------------------------------------------------ volume

    private fun gain(): Float {
        val v = volume.toFloat() / MAX_VOLUME
        return v * v * if (ducked) 0.15f else 1f
    }

    private val unduck = Runnable {
        ducked = false
        player?.setVolume(gain())
    }

    /** Une sonnerie de Toque (minuteur, pesée, alerte) passe devant : la radio baisse le temps qu'elle joue. */
    private fun duck(ms: Int) {
        main.removeCallbacks(unduck)
        ducked = true
        player?.setVolume(gain())
        main.postDelayed(unduck, ms + 300L)
    }

    // ------------------------------------------------------------------ annuaire

    /** Stations de l'annuaire ([RadioStations.searchPath]) ; null si aucun serveur ne répond. */
    fun search(query: String, then: (List<RadioStation>?) -> Unit) {
        val country = RadioStations.country(TimeZone.getDefault().id, I18n.code)
        ask(RadioStations.searchPath(query, country)) { body ->
            val found = try { body?.let { RadioStations.parse(it) } } catch (_: Exception) { null }
            main.post { then(found) }
        }
    }

    private fun ask(path: String, then: (String?) -> Unit) {
        net.execute {
            var body: String? = null
            for (server in RadioStations.SERVERS) {
                try {
                    body = fetch(server + path)
                    break
                } catch (_: IOException) {
                }
            }
            then(body)
        }
    }

    // ------------------------------------------------------------------ titre du morceau

    private var following = false

    /**
     * Le lecteur d'Android ne donne pas le titre du morceau : une seconde connexion, brève, le lit toutes les
     * [TITLE_MS], seulement pendant que l'écran Radio le montre.
     */
    fun followTitle(on: Boolean) {
        following = on
        main.removeCallbacks(titleTick)
        if (on) titleTick.run()
    }

    private val titleTick = object : Runnable {
        override fun run() {
            if (!following) return
            val s = station
            if (s != null && state == State.PLAYING) net.execute {
                val title = try { readTitle(s.url) } catch (_: Exception) { "" }
                main.post {
                    if (station == s && state == State.PLAYING && title != songTitle) {
                        songTitle = title
                        notifyListeners()
                    }
                }
            }
            main.postDelayed(this, if (state == State.PLAYING) TITLE_MS else 2_000L)
        }
    }

    private fun readTitle(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.setRequestProperty("User-Agent", Http.userAgent)
            c.setRequestProperty("Icy-MetaData", "1")
            val interval = c.getHeaderFieldInt("icy-metaint", 0)
            if (interval !in 1..IcyTitle.MAX_INTERVAL) return ""
            return IcyTitle.read(c.inputStream, interval)
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val MAX_VOLUME = 10
        /** Sans son au bout de ce délai, nouvel essai (le flux décodé ici démarre en quelques secondes). */
        const val CONNECT_MS = 30_000L

        fun isHls(url: String) = url.substringBefore('?').lowercase().endsWith(".m3u8")
        private const val STEADY_MS = 30_000L
        private const val TITLE_MS = 30_000L
        /** Attente avant chaque nouvel essai. */
        val RETRY_MS = longArrayOf(1_000, 3_000, 8_000)
    }
}

/** Le lecteur d'Android ; il passe par les connexions de l'appli, donc aussi par [app.toque.ExtraRoots]. */
private class AndroidStreamPlayer(url: String, volume: Float, private val events: StreamPlayer.Events) : StreamPlayer {
    private val mp = MediaPlayer()
    private var released = false

    init {
        @Suppress("DEPRECATION")
        mp.setAudioStreamType(AudioManager.STREAM_MUSIC)
        mp.setVolume(volume, volume)
        mp.setOnPreparedListener { it.start(); events.playing() }
        mp.setOnCompletionListener { events.lost() }
        mp.setOnErrorListener { _, _, _ -> events.lost(); true }
        mp.setOnInfoListener { _, what, _ ->
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) events.buffering()
            else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) events.playing()
            false
        }
        try {
            mp.setDataSource(url)
            mp.prepareAsync()
        } catch (_: Exception) {
            events.lost()
        }
    }

    override fun setVolume(v: Float) {
        if (!released) mp.setVolume(v, v)
    }

    override fun release() {
        if (released) return
        released = true
        mp.setOnPreparedListener(null)
        mp.setOnCompletionListener(null)
        mp.setOnErrorListener(null)
        mp.setOnInfoListener(null)
        // Sur Android 6, fermer un lecteur qui attend encore le réseau peut bloquer plusieurs secondes.
        RELEASER.execute { mp.release() }
    }

    private companion object {
        val RELEASER = Executors.newCachedThreadPool { r -> Thread(r, "toque-radio-fin").apply { isDaemon = true } }
    }
}
