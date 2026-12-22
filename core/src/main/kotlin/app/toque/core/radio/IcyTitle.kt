package app.toque.core.radio

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Titre du morceau dans un flux Shoutcast ou Icecast : tous les [read] octets de son annoncés par l'en-tête
 * « icy-metaint », le serveur glisse un bloc `StreamTitle='Artiste - Titre';`.
 */
object IcyTitle {
    /** Au-delà, l'intervalle annoncé n'est pas crédible : on ne télécharge pas le flux pour un titre. */
    const val MAX_INTERVAL = 256 * 1024

    /** Lit jusqu'au premier bloc ; vide si le serveur n'y donne pas de titre. */
    fun read(input: InputStream, interval: Int): String {
        require(interval in 1..MAX_INTERVAL)
        val buf = ByteArray(8192)
        var left = interval
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left, buf.size))
            if (n < 0) throw EOFException()
            left -= n
        }
        val size = input.read()
        if (size < 0) throw EOFException()
        val block = ByteArray(size * 16)
        var pos = 0
        while (pos < block.size) {
            val n = input.read(block, pos, block.size - pos)
            if (n < 0) throw EOFException()
            pos += n
        }
        return parse(text(block))
    }

    fun parse(meta: String): String {
        val key = "StreamTitle='"
        val from = meta.indexOf(key)
        if (from < 0) return ""
        val start = from + key.length
        // Un titre peut contenir une apostrophe : il finit à « '; », pas à la première.
        val end = meta.indexOf("';", start).takeIf { it >= 0 } ?: meta.trimEnd('\u0000', '\'').length
        return meta.substring(start, maxOf(start, end)).trim().trim('-').trim()
    }

    /** UTF-8 le plus souvent ; les anciens serveurs envoient du latin. */
    private fun text(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString()
    } catch (_: CharacterCodingException) {
        String(b, Charsets.ISO_8859_1)
    }
}
