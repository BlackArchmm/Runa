package com.obinot.app.ai

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Resumir / Analizar "a lo Open Essential" (Runa 1.0.1).
 *
 * En vez de pedir texto libre (donde un modelo pequeño rellena, cambia de persona o da la vuelta
 * a una negación), se le pide RELLENAR CAMPOS cortos en JSON, con una gramática GBNF que obliga
 * a que la respuesta sea exactamente ese JSON y con límites de longitud (no puede enrollarse).
 * Las fechas relativas ("mañana") se resuelven con la fecha de hoy. El Markdown lo monta Kotlin:
 * así nunca hay secciones vacías ni "No hay decisiones".
 */
object StructuredNotes {
    private const val TAG = "OL-struct"
    private const val MAX_TOKENS = 1200

    data class Task(val title: String, val due: String)
    data class Event(val title: String, val start: String, val place: String)
    data class Notes(
        val important: String, val summary: String, val points: List<String>,
        val items: List<String>, val tasks: List<Task>, val events: List<Event>
    )

    // ---------- Gramática (GBNF de llama.cpp) ----------
    private val GRAMMAR: String = buildString {
        fun field(k: String, rule: String) = "\"\\\"$k\\\":\" ws $rule"
        fun list(item: String, max: Int) = "\"[\" ws ( $item ( \",\" ws $item ){0,${max - 1}} )? ws \"]\""
        fun str(name: String, max: Int) = "$name ::= \"\\\"\" char{0,$max} \"\\\"\"\n"
        val fields = listOf(
            field("important", "s-sent"),
            field("summary", "s-summary"),
            field("points", list("s-item", 5)),
            field("items", list("s-short", 12)),
            field("tasks", list("task", 6)),
            field("events", list("event", 3)),
        )
        append("root ::= \"{\" ws ").append(fields.joinToString(" \",\" ws ")).append(" ws \"}\"\n")
        append("task ::= \"{\" ws ").append(field("title", "s-item")).append(" \",\" ws ")
            .append(field("due", "s-date")).append(" ws \"}\"\n")
        append("event ::= \"{\" ws ").append(field("title", "s-item")).append(" \",\" ws ")
            .append(field("start", "s-date")).append(" \",\" ws ")
            .append(field("place", "s-short")).append(" ws \"}\"\n")
        append(str("s-sent", 200)); append(str("s-summary", 400)); append(str("s-item", 140)); append(str("s-short", 60))
        append("s-date ::= \"\\\"\" [0-9T:-]{0,16} \"\\\"\"\n")
        append("char ::= [^\"\\\\\\x7F\\x00-\\x1F] | \"\\\\\" ([\"\\\\/bfnrt] | \"u\" [0-9a-fA-F]{4})\n")
        append("ws ::= [ \\t\\n]{0,24}\n")
    }

    private fun prompt(language: String, today: LocalDate): String {
        val f = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", Locale.ENGLISH)
        val day = today.format(f)
        val tomorrow = today.plusDays(1).format(f)
        return """You turn a voice note into short notes for the person who recorded it.
(For resolving dates only: the note was recorded on $day; "today"/"tonight" = $day, "tomorrow" = $tomorrow. If the note says only a time, e.g. "at 10 at night", the date is $day.)
Reply with only one JSON object with these keys in this order. Leave a field empty ("" or []) when the note doesn't say it; never guess.
- "important": ONE sentence with the most useful thing to remember, preferring something the person has to DO (a purchase, a task, an appointment) over a comment.
- "summary": 1-2 sentences with what the note is about.
- "points": up to 5 other key points, one short sentence each. Do not repeat "important", the items or the tasks.
- "items": if the note lists things (to buy, bring, pack...), one entry per thing, starting with its quantity written in digits when the note gives one. Otherwise [].
- "tasks": things the person says they have to do, as {"title": ..., "due": "yyyy-MM-dd" or ""}; the due date only if the note gives one (resolve "tomorrow" with today's date). If a task is buying the listed items, don't repeat the whole list in it: just refer to the list.
- "events": appointments or plans with a date, as {"title", "start": "yyyy-MM-ddTHH:mm" or "yyyy-MM-dd", "place"}; only when the note gives the date.
Write every value in $language, in FIRST PERSON as the person's own notes ("Tengo que...", "Mañana voy a..."); never "the user", "the speaker" or "the person".
Copy names, places, numbers and words exactly as said. Keep negations exactly: if something was NOT the case, say it was NOT. Use only what the note says: no advice, no opinions, no context that was not said."""
    }

    /** null si el modelo no devolvió un JSON válido (entonces se usa el camino de texto libre). */
    fun extract(ctx: Context, text: String, language: String, recordedAt: Long = System.currentTimeMillis()): Notes? {
        val raw = LocalAi.generate(
            ctx, prompt(language, java.time.Instant.ofEpochMilli(recordedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()), "Voice note transcript (may contain recognition mistakes):\n\"\"\"\n$text\n\"\"\"",
            maxTokens = MAX_TOKENS, s = Sampling.NOTES, quality = true, grammar = GRAMMAR
        )
        return try { parse(raw) } catch (e: Exception) {
            Log.w(TAG, "JSON no válido (${e.message}): ${raw.take(200)}"); null
        }
    }

    private fun parse(raw: String): Notes {
        val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
        fun strs(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it).trim() }.filter { it.isNotEmpty() }
        val tasks = j.optJSONArray("tasks")?.let { a -> (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { Task(it.optString("title").trim(), it.optString("due").trim()) } } }
            ?.filter { it.title.isNotEmpty() } ?: emptyList()
        val events = j.optJSONArray("events")?.let { a -> (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { Event(it.optString("title").trim(), it.optString("start").trim(), it.optString("place").trim()) } } }
            ?.filter { it.title.isNotEmpty() && it.start.isNotEmpty() } ?: emptyList()
        val points = strs(j.optJSONArray("points")).map(::firstPerson)
        var important = firstPerson(j.optString("important").trim())
        // Si el modelo deja "important" vacío: lo más útil suele ser la primera cita o tarea.
        if (important.isEmpty()) important = events.firstOrNull()?.title ?: tasks.firstOrNull()?.title ?: ""
        return Notes(
            important, firstPerson(j.optString("summary").trim()), points,
            strs(j.optJSONArray("items")), tasks, events
        )
    }

    /**
     * Quita arranques en tercera persona que el modelo pone aunque se le pida lo contrario:
     * "La nota menciona que…", "El hablante dice…", "El usuario quiere…", "In this note…".
     */
    private val VERBS = "menciona|habla de|dice|indica|comenta|explica|cuenta|describe|recoge|mentions|says|talks about|describes"
    private val THIRD_PERSON = Regex(
        "^(?:(?:en )?(?:la nota|el audio|la grabaci[oó]n|this note|the note|the recording) (?:$VERBS)(?: que| that)?" +
            "|(?:el hablante|el usuario|the speaker|the user)(?: (?:$VERBS))?(?: que| that)?)[\\s,:]*",
        RegexOption.IGNORE_CASE
    )
    private fun firstPerson(s: String): String {
        val t = s.replace(THIRD_PERSON, "").trim()
        if (t.isEmpty() || t == s) return s
        return t.replaceFirstChar { it.uppercase() }
    }

    // ---------- Markdown ----------
    private fun locale(language: String): Locale = when {
        language.startsWith("Spanish", true) -> Locale("es", "ES")
        language.startsWith("Catalan", true) -> Locale("ca", "ES")
        language.startsWith("Portuguese", true) -> Locale("pt", "PT")
        language.startsWith("French", true) -> Locale.FRENCH
        language.startsWith("Italian", true) -> Locale.ITALIAN
        language.startsWith("German", true) -> Locale.GERMAN
        else -> Locale.ENGLISH
    }

    private fun prettyDate(iso: String, language: String): String = try {
        val loc = locale(language)
        if (iso.contains('T')) java.time.LocalDateTime.parse(iso).format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", loc))
        else LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("EEE d MMM", loc))
    } catch (_: Exception) { iso }

    private data class H(val key: String, val summary: String, val points: String, val list: String, val tasks: String, val events: String)
    private fun h(language: String) = when {
        language.startsWith("Spanish", true) -> H("Lo más importante", "Resumen", "Puntos principales", "Lista", "Tareas", "Citas y planes")
        language.startsWith("Catalan", true) -> H("El més important", "Resum", "Punts principals", "Llista", "Tasques", "Cites i plans")
        language.startsWith("Portuguese", true) -> H("O mais importante", "Resumo", "Pontos principais", "Lista", "Tarefas", "Compromissos")
        language.startsWith("French", true) -> H("L'essentiel", "Résumé", "Points principaux", "Liste", "Tâches", "Rendez-vous")
        language.startsWith("Italian", true) -> H("La cosa più importante", "Riassunto", "Punti principali", "Lista", "Attività", "Appuntamenti")
        language.startsWith("German", true) -> H("Das Wichtigste", "Zusammenfassung", "Hauptpunkte", "Liste", "Aufgaben", "Termine")
        else -> H("Key takeaway", "Summary", "Main points", "List", "Tasks", "Appointments")
    }

    private fun taskLine(t: Task, language: String) =
        "- [ ] ${t.title}" + if (t.due.isNotEmpty()) " — ${prettyDate(t.due, language)}" else ""
    private fun eventLine(e: Event, language: String) =
        "- ${e.title} — ${prettyDate(e.start, language)}" + if (e.place.isNotEmpty()) " · ${e.place}" else ""

    /** Resumir: lo esencial, sin encabezados grandes. */
    fun renderSummary(n: Notes, language: String): String? {
        val hh = h(language)
        val out = StringBuilder()
        val lead = n.summary.ifEmpty { n.important }
        if (lead.isNotEmpty()) out.append(lead).append("\n\n")
        if (n.items.isNotEmpty()) out.append("**${hh.list}:**\n").append(n.items.joinToString("\n") { "- $it" }).append("\n\n")
        if (n.tasks.isNotEmpty()) out.append("**${hh.tasks}:**\n").append(n.tasks.joinToString("\n") { taskLine(it, language) }).append("\n\n")
        if (n.events.isNotEmpty()) out.append("**${hh.events}:**\n").append(n.events.joinToString("\n") { eventLine(it, language) }).append("\n\n")
        return out.toString().trim().ifEmpty { null }
    }

    /** Analizar: secciones con título; solo las que tienen contenido. */
    fun renderAnalysis(n: Notes, language: String): String? {
        val hh = h(language)
        val out = StringBuilder()
        fun sec(title: String, body: String) { if (body.isNotBlank()) out.append("## $title\n").append(body.trim()).append("\n\n") }
        sec(hh.key, n.important)
        sec(hh.summary, if (n.summary != n.important) n.summary else "")
        sec(hh.points, n.points.filter { it != n.important }.joinToString("\n") { "- $it" })
        sec(hh.list, n.items.joinToString("\n") { "- $it" })
        sec(hh.tasks, n.tasks.joinToString("\n") { taskLine(it, language) })
        sec(hh.events, n.events.joinToString("\n") { eventLine(it, language) })
        return out.toString().trim().ifEmpty { null }
    }
}
