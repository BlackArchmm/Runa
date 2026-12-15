package com.obinot.app.ai

import android.content.Context
import android.util.Log
import com.obinot.app.data.NoteEntity
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Runa 1.0.5: búsqueda por significado para "Pregunta a tus notas".
 *
 * Cada nota se convierte (una vez) en un vector con EmbeddingGemma; la pregunta también, y se
 * comparan por coseno. Así "lo de las naranjas" encuentra la nota de "las cajas de la cámara de
 * David" aunque no compartan palabras. Los vectores se guardan en un fichero propio (no en la base
 * de datos) con una huella del texto: si la nota cambia, se vuelve a calcular.
 *
 * Si el modelo no está descargado, todo esto se salta y el chat busca solo por palabras y fechas.
 */
object NoteEmbeddings {
    private const val TAG = "OL-embed"
    private const val FILE = "note_embeddings.bin"
    private const val VERSION = 1
    private const val DOC_CHARS = 1500

    private data class Entry(val hash: Int, val vec: FloatArray)
    private val cache = HashMap<Int, Entry>()
    private var loaded = false

    fun available(ctx: Context) = LocalModels.isReady(LocalModels.EMBED_GEMMA)

    // Plantillas que recomienda Google para EmbeddingGemma (consulta vs. documento).
    private fun queryText(q: String) = "task: search result | query: $q"
    private fun docText(n: NoteEntity): String {
        val summary = n.summary?.replace(Regex("<!--BINOT_META:.*?-->"), "")?.trim().orEmpty()
        val body = (n.rawText.removePrefix(com.obinot.app.utils.AudioRecorderManager.PHONE_TRANSCRIPTION_MARKER).trim() +
            if (summary.isNotEmpty()) "\n$summary" else "").take(DOC_CHARS)
        return "title: ${n.title.ifBlank { "none" }} | text: $body"
    }

    /**
     * Parecido (−1…1) de cada nota con la pregunta, por id. Calcula antes los vectores que falten.
     * Devuelve null si no se puede (sin modelo, o falla): el llamador busca solo por palabras.
     */
    fun similarities(ctx: Context, question: String, notes: List<NoteEntity>): Map<Int, Float>? {
        if (!available(ctx)) return null
        return try {
            load(ctx)
            val todo = notes.filter { n -> cache[n.id]?.hash != docText(n).hashCode() }
            val texts = listOf(queryText(question)) + todo.map { docText(it) }
            if (todo.isNotEmpty()) LocalAi.statusListener?.invoke("Preparando la búsqueda (${todo.size} ${if (todo.size == 1) "nota nueva" else "notas nuevas"})…")
            val vecs = LocalAi.embed(ctx, texts)
            todo.forEachIndexed { i, n -> cache[n.id] = Entry(docText(n).hashCode(), vecs[i + 1]) }
            // Olvidar notas que ya no existen.
            val ids = notes.map { it.id }.toSet()
            cache.keys.retainAll(ids)
            if (todo.isNotEmpty()) save(ctx)
            val q = vecs[0]
            notes.associate { n -> n.id to (cache[n.id]?.vec?.let { dot(q, it) } ?: 0f) }
        } catch (e: Exception) {
            Log.w(TAG, "búsqueda por significado no disponible: ${e.message}")
            null
        }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    @Synchronized
    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val f = File(ctx.filesDir, FILE)
        if (!f.exists()) return
        try {
            DataInputStream(f.inputStream().buffered()).use { inp ->
                if (inp.readInt() != VERSION) return
                repeat(inp.readInt()) {
                    val id = inp.readInt(); val hash = inp.readInt(); val n = inp.readInt()
                    val v = FloatArray(n) { inp.readFloat() }
                    cache[id] = Entry(hash, v)
                }
            }
        } catch (e: Exception) { Log.w(TAG, "caché dañada, se rehace: ${e.message}"); cache.clear() }
    }

    @Synchronized
    private fun save(ctx: Context) {
        try {
            val tmp = File(ctx.filesDir, "$FILE.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(VERSION); out.writeInt(cache.size)
                for ((id, e) in cache) {
                    out.writeInt(id); out.writeInt(e.hash); out.writeInt(e.vec.size)
                    e.vec.forEach { out.writeFloat(it) }
                }
            }
            tmp.renameTo(File(ctx.filesDir, FILE))
        } catch (e: Exception) { Log.w(TAG, "no se pudo guardar la caché: ${e.message}") }
    }

    /** Al borrar el modelo de búsqueda, los vectores ya no sirven. */
    fun clear(ctx: Context) {
        cache.clear(); loaded = true
        File(ctx.filesDir, FILE).delete()
    }
}
