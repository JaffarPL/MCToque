package app.toque.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.web.RecipeSite
import app.toque.core.web.RecipeSites
import app.toque.ui.Icon
import app.toque.ui.KnobFocus
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.TouchWatch
import app.toque.ui.Ui
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

/** Menu des sites de recettes à lire dans Toque (sans import ni adaptation au robot). */
class WebRecipesScreen(a: MainActivity) : Screen(a) {
    override val title = tr("Recettes du web")
    private val cards = ArrayList<View>()
    private val knob by lazy { KnobFocus(view, SitesKnob()) }

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(28), Ui.u(10), Ui.u(24), Ui.u(24))
        root.addView(Ui.text(c, tr("Choisissez un site : ses recettes se lisent ici, sans réglage du robot."), 20f, Ui.TEXT2), Ui.lp(b = 18))
        val row = Ui.horizontal(c)
        RecipeSites.ALL.forEachIndexed { i, site ->
            val card = card(site)
            cards += card
            row.addView(card, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { if (i > 0) leftMargin = Ui.u(16) })
        }
        root.addView(row, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return TouchWatch(c) { knob.hide() }.apply { addView(root, Ui.flp()) }
    }

    private fun card(site: RecipeSite): View {
        val card = Ui.vertical(c, Gravity.CENTER)
        card.background = Ui.pressable(if (Ui.theme.raisedControls) Ui.reliefSurface(26f)
            else Ui.round(Ui.SURFACE, 26f, Ui.STROKE, 1f), 26f)
        card.addView(Icon(c, Icon.Kind.GLOBE, Ui.ACCENT_INK), LinearLayout.LayoutParams(Ui.u(84), Ui.u(84)))
        card.addView(Ui.text(c, site.name, 32f, Ui.TEXT, Ui.MEDIUM), Ui.lp(Ui.WRAP, Ui.WRAP, t = 20))
        card.addView(Ui.text(c, site.domain, 18f, Ui.TEXT2), Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        card.isClickable = true
        card.setOnClickListener { a.push(WebRecipeScreen(a, site)) }
        return card
    }

    private inner class SitesKnob : KnobFocus.Slots {
        override val size: Int get() = cards.size
        override fun start(): Int = 0
        override fun usable(i: Int): Boolean = i in cards.indices
        override fun mark(i: Int, on: Boolean) = KnobFocus.frame(cards[i], on, 26f)
        override fun activate(i: Int) { cards[i].performClick() }
    }

    override fun onKnob(delta: Int): Boolean {
        knob.turn(delta)
        return true
    }

    override fun onKnobPress(): Boolean {
        knob.press()
        return true
    }

    override fun onHide() = knob.reset()
}

/**
 * Un site de recettes, tel qu'il est. On n'en sort pas : les liens vers d'autres sites ne s'ouvrent pas.
 * Retour remonte d'abord les pages lues ; la molette fait défiler la page.
 */
class WebRecipeScreen(a: MainActivity, private val site: RecipeSite) : Screen(a) {
    override val title = site.name
    private lateinit var holder: FrameLayout
    private lateinit var progress: View
    private lateinit var message: LinearLayout
    private lateinit var messageText: TextView
    private var web: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    /** Page demandée, reprise par « Réessayer ». */
    private var wanted = site.home
    /** Android 6 ignore les autorités récentes : après un refus de sa part, Toque télécharge lui-même (voir [fetch]). */
    @Volatile private var ownDownloads = false

    override fun build(): View {
        // Le WebView garde un moteur de navigateur entier : libéré dès que l'écran a quitté la pile (1 Go de RAM).
        val root = object : FrameLayout(c) {
            override fun onDetachedFromWindow() {
                super.onDetachedFromWindow()
                main.post { if (a.isDestroyed || !a.isOnStack(this@WebRecipeScreen)) release() }
            }
        }
        holder = FrameLayout(c)
        root.addView(holder, Ui.flp())
        progress = View(c).apply { setBackgroundColor(Ui.ACCENT); pivotX = 0f; visibility = View.GONE }
        root.addView(progress, Ui.flp(Ui.MATCH, Ui.u(4), Gravity.TOP))
        message = Ui.vertical(c, Gravity.CENTER)
        message.background = Ui.background()
        message.isClickable = true
        message.visibility = View.GONE
        messageText = Ui.text(c, "", 22f, Ui.TEXT2).apply { gravity = Gravity.CENTER }
        message.addView(messageText, Ui.lp(Ui.WRAP, Ui.WRAP, b = 20))
        message.addView(Ui.button(c, tr("Réessayer"), Ui.Style.PRIMARY, Icon.Kind.SYNC) { open(wanted) }, Ui.lp(Ui.WRAP, Ui.WRAP))
        root.addView(message, Ui.flp())
        open(site.home)
        return root
    }

    private fun open(url: String) {
        wanted = url
        message.visibility = View.GONE
        val w = web ?: create() ?: return
        w.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(): WebView? {
        val w = try {
            WebView(c)
        } catch (e: Exception) {
            // Composant WebView d'Android absent ou en cours de mise à jour.
            a.app.log.write("web", "WebView indisponible : $e")
            fail(tr("Le navigateur d'Android ne répond pas sur ce robot."))
            return null
        }
        w.setBackgroundColor(Color.WHITE)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
        }
        w.webViewClient = Client()
        w.webChromeClient = Chrome()
        holder.addView(w, Ui.flp())
        web = w
        return w
    }

    private fun release() {
        val w = web ?: return
        web = null
        holder.removeView(w)
        w.destroy()
    }

    private fun fail(text: String) {
        progress.visibility = View.GONE
        messageText.text = text
        message.visibility = View.VISIBLE
    }

    override fun onShow() {
        web?.onResume()
    }

    override fun onHide() {
        web?.onPause()
    }

    override fun onBack(): Boolean {
        val w = web ?: return false
        if (!w.canGoBack()) return false
        message.visibility = View.GONE
        w.goBack()
        return true
    }

    override fun onKnob(delta: Int): Boolean {
        // Clavier ouvert (recherche du site) : les flèches restent au champ.
        if (a.keyboardHeight > 0) return false
        val w = web ?: return true
        val dir = if (delta > 0) 1 else -1
        if (w.canScrollVertically(dir)) w.scrollBy(0, dir * Ui.u(KNOB_SCROLL))
        return true
    }

    /** Entrée valide la recherche quand le clavier est ouvert ; sinon l'appui ne fait rien ici. */
    override fun onKnobPress(): Boolean = a.keyboardHeight == 0

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, percent: Int) {
            progress.visibility = if (percent < 100) View.VISIBLE else View.GONE
            progress.scaleX = percent / 100f
        }

        // Aucune fenêtre de page par-dessus les commandes du robot.
        override fun onJsAlert(view: WebView, url: String?, text: String?, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsConfirm(view: WebView, url: String?, text: String?, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsPrompt(view: WebView, url: String?, text: String?, value: String?, result: JsPromptResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsBeforeUnload(view: WebView, url: String?, text: String?, result: JsResult): Boolean {
            result.confirm()
            return true
        }
    }

    private inner class Client : WebViewClient() {
        /** Android 6 : seule cette forme existe ; elle ne dit pas si le lien vient d'un cadre (publicité). */
        @Deprecated("Android 6")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = !site.owns(url)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (site.owns(url)) return false
            if (!request.isForMainFrame) return request.url.scheme != "https"
            if (request.hasGesture()) a.toast(tr("Ce lien mène à un autre site : il ne s'ouvre pas ici."), Ui.WARN)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (site.owns(url)) wanted = url
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) unreachable("${error.errorCode} ${error.description}")
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // Jamais « continuer quand même ». Android 6 et 7.0 n'ont pas les autorités récentes : la page
            // est redemandée par les connexions de Toque, qui vérifient le certificat avec elles (ExtraRoots).
            handler.cancel()
            if (Build.VERSION.SDK_INT > 25 || ownDownloads || !error.hasError(SslError.SSL_UNTRUSTED)) {
                if (site.owns(error.url)) a.app.log.write("web", "certificat refusé : $error")
                return
            }
            ownDownloads = true
            a.app.log.write("web", "certificat inconnu d'Android : pages téléchargées par Toque")
            main.post { if (web != null) open(wanted) }
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (ownDownloads && request.method == "GET" && request.url.scheme == "https") fetch(request) else null

        /** Le moteur du navigateur s'est arrêté (mémoire) : sans cette réponse, Android arrêterait Toque avec lui. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === web) {
                release()
                fail(tr("La page s'est arrêtée."))
            }
            return true
        }
    }

    private fun unreachable(cause: String) {
        a.app.log.write("web", "${site.domain} : $cause")
        fail(tr("Page indisponible. Vérifiez le Wi-Fi du robot."))
    }

    /** Télécharge une ressource pour le WebView (fil du WebView), certificat vérifié avec les racines d'[app.toque.ExtraRoots]. */
    private fun fetch(request: WebResourceRequest): WebResourceResponse {
        val url = request.url.toString()
        val cookies = CookieManager.getInstance()
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            // Compression : laissée à la connexion, qui décompresse alors elle-même.
            for ((k, v) in request.requestHeaders) if (!k.equals("Accept-Encoding", true)) conn.setRequestProperty(k, v)
            cookies.getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            val code = conn.responseCode
            val headers = LinkedHashMap<String, String>()
            for ((k, values) in conn.headerFields) {
                if (k == null) continue
                if (k.equals("Set-Cookie", true)) values.forEach { cookies.setCookie(url, it) }
                else if (!k.equals("Content-Encoding", true) && !k.equals("Content-Length", true)) headers[k] = values.joinToString(", ")
            }
            val type = conn.contentType.orEmpty()
            val mime = type.substringBefore(';').trim().ifEmpty { "application/octet-stream" }
            val charset = Regex("charset=\"?([^\";\\s]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)
            val body = (if (code >= 400) conn.errorStream else conn.inputStream) ?: ByteArrayInputStream(ByteArray(0))
            // WebResourceResponse n'accepte pas les redirections (vers http, non suivies) ni un motif vide.
            if (code in 300..399) failed(request, "redirection $code")
            else WebResourceResponse(mime, charset, code, conn.responseMessage.orEmpty().ifEmpty { "HTTP" }, headers, body)
        } catch (e: Exception) {
            conn.disconnect()
            failed(request, e.toString())
        }
    }

    private fun failed(request: WebResourceRequest, cause: String): WebResourceResponse {
        if (request.isForMainFrame) main.post { if (web != null) unreachable(cause) }
        return WebResourceResponse("text/plain", "utf-8", 504, "Unavailable", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    private companion object {
        /** Défilement d'un cran de molette (unités de [Ui.u]). */
        const val KNOB_SCROLL = 110
    }
}
