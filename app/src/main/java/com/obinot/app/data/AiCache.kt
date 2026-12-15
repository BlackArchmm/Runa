package com.obinot.app.data

import org.json.JSONObject

/**
 * Runa 1.0.5: cada nota guarda sus resultados de IA por modo (0 corregido, 1 resumen, 2 análisis)
 * en NoteEntity.aiResults. El que se ve en pantalla sigue siendo NoteEntity.summary; su modo se
 * sabe por la marca <!--BINOT_META:idioma_modo_formato--> que llevan todos los resultados.
 * "s" guarda la extracción estructurada (JSON): Resumen y Análisis salen de ella, así que cuando
 * existe, el otro modo se monta al instante sin volver a llamar al modelo.
 */
object AiCache {
    private val META = Regex("<!--BINOT_META:.*_(\\d)_(\\d)-->")

    fun taskOf(summary: String?): Int? =
        summary?.let { META.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** Lo guardado + lo que se ve ahora (las notas antiguas solo tienen summary). */
    fun read(n: NoteEntity): MutableMap<String, String> {
        val m = linkedMapOf<String, String>()
        n.aiResults?.let {
            try { val j = JSONObject(it); j.keys().forEach { k -> m[k] = j.getString(k) } } catch (_: Exception) {}
        }
        val t = taskOf(n.summary)
        if (t != null && n.summary != null && !m.containsKey("$t")) m["$t"] = n.summary
        return m
    }

    fun write(m: Map<String, String>): String? = if (m.isEmpty()) null else JSONObject(m).toString()

    /** Copia el summary visible a su hueco (tras generar, editar o marcar casillas). */
    fun sync(n: NoteEntity): NoteEntity {
        val t = taskOf(n.summary) ?: return n
        val m = read(n); m["$t"] = n.summary!!
        return n.copy(aiResults = write(m))
    }

    fun cachedTasks(n: NoteEntity?): Set<Int> =
        if (n == null) emptySet() else read(n).keys.mapNotNull { it.toIntOrNull() }.toSet()
}
