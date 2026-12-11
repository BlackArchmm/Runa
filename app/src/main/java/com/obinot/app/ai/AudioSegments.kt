package com.obinot.app.ai

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Runa 1.0.3 — "toca una frase y suena desde ahí".
 *
 * Whisper divide la transcripción en segmentos (frases) con su inicio y fin. Se guardan en un
 * fichero al lado del audio (`<audio>.segs.json`), así no hace falta tocar la base de datos.
 * Al mostrar la nota se buscan esos segmentos, en orden, dentro del texto de la transcripción:
 * si el usuario la ha editado y ya no cuadran, simplemente no se activa (la nota sigue normal).
 */
object AudioSegments {
    private const val TAG = "OL-segs"

    /** Un segmento ya situado en el texto: [start, end) son posiciones de carácter. */
    data class Mapped(val start: Int, val end: Int, val startMs: Long, val endMs: Long)

    private fun file(audioPath: String) = File("$audioPath.segs.json")

    fun save(audioPath: String, segments: List<LocalAi.Segment>) {
        try {
            if (segments.isEmpty()) { file(audioPath).delete(); return }
            val a = JSONArray()
            segments.forEach { a.put(JSONObject().put("s", it.startMs).put("e", it.endMs).put("t", it.text)) }
            file(audioPath).writeText(a.toString())
        } catch (e: Exception) { Log.w(TAG, "no se pudieron guardar los tiempos: ${e.message}") }
    }

    fun load(audioPath: String?): List<LocalAi.Segment> {
        if (audioPath.isNullOrBlank()) return emptyList()
        val f = file(audioPath)
        if (!f.exists()) return emptyList()
        return try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                LocalAi.Segment(o.getLong("s"), o.getLong("e"), o.getString("t"))
            }
        } catch (e: Exception) { Log.w(TAG, "tiempos ilegibles: ${e.message}"); emptyList() }
    }

    fun delete(audioPath: String?) { if (!audioPath.isNullOrBlank()) file(audioPath).delete() }

    /**
     * Sitúa cada segmento en [text], en orden. Devuelve null si casi nada cuadra (texto editado,
     * reprocesado en la nube…): entonces la transcripción se muestra sin frases tocables.
     */
    fun map(text: String, segments: List<LocalAi.Segment>): List<Mapped>? {
        if (segments.isEmpty() || text.isBlank()) return null
        val out = ArrayList<Mapped>()
        var cursor = 0
        for (s in segments) {
            val needle = s.text.trim()
            if (needle.isEmpty()) continue
            var idx = text.indexOf(needle, cursor)
            if (idx < 0) idx = text.indexOf(needle, cursor, ignoreCase = true)
            if (idx < 0) continue
            out += Mapped(idx, idx + needle.length, s.startMs, s.endMs)
            cursor = idx + needle.length
        }
        return if (out.size * 2 >= segments.size) out else null
    }

    /** Segmento que contiene la posición [offset] del texto (o el más cercano por delante). */
    fun atOffset(mapped: List<Mapped>, offset: Int): Mapped? =
        mapped.firstOrNull { offset in it.start until it.end }
            ?: mapped.lastOrNull { it.start <= offset }

    /** Segmento que suena en el instante [ms]. */
    fun atTime(mapped: List<Mapped>, ms: Long): Mapped? =
        mapped.lastOrNull { it.startMs <= ms }?.takeIf { ms < it.endMs + 400 }
}
