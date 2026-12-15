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
        // Días de la semana ya resueltos: "el lunes" = el próximo lunes después del día de grabación.
        val week = (2L..7L).joinToString(", ") { today.plusDays(it).format(f) }
        return """You turn a voice note into short notes for the person who recorded it.
(For resolving dates only: the note was recorded on $day; "today"/"tonight" = $day, "tomorrow" = $tomorrow. If the note says only a time, e.g. "at 10 at night", the date is $day. A weekday name means the next one after the recording day: $week. Each thing keeps its own day: do not move one plan to another plan's day. Plans told in a row ("then", "after that") with no new day are on the SAME day as the plan before them; "all in one day" means they all share that day.)
Reply with only one JSON object with these keys in this order. Leave a field empty ("" or []) when the note doesn't say it; never guess.
- "important": ONE sentence with the most useful thing to remember, preferring something the person has to DO (a purchase, a task, an appointment) over a comment.
- "summary": 1-2 sentences with what the note is about.
- "points": up to 5 other key points, one short sentence each. Do not repeat "important", the items or the tasks.
- "items": if the note lists things (to buy, bring, pack...), one entry per thing, starting with its quantity written in digits when the note gives an exact one. Keep the unit or container the quantity counts (boxes, kilos, bags, bottles...): if it counts containers, write the containers, never that number of single things. A vague or missing amount ("some", "a few", "half") gets no number: then write only the thing, with nothing added. Otherwise [].
- "tasks": EVERY separate thing the person says they have to do, one per task and in the order said, also the ones for later days, as {"title": ..., "due": "yyyy-MM-ddTHH:mm" when a time is said, "yyyy-MM-dd" with only a day, or ""}; the due date only if the note gives one. If a task is buying the listed items, don't repeat the whole list in it: just refer to the list.
- "events": appointments or planned outings with a date, as {"title", "start": "yyyy-MM-ddTHH:mm" or "yyyy-MM-dd", "place"}; only when the note gives the date. A time to wake up or get up is not an event. Don't repeat an event as a task.
Write every value in $language, in FIRST PERSON as the person's own notes ("Tengo que...", "Mañana voy a..."), with first-person possessives for their own family and things; never "the user", "the speaker", "the person", or third-person verbs and possessives about them.
Copy names, places, numbers and words exactly as said. Keep negations exactly: if something was NOT the case, say it was NOT. Use only what the note says: no advice, no opinions, no context that was not said."""
    }

    /**
     * Día de referencia para "hoy/mañana". De madrugada (antes de las 5) la gente sigue hablando del
     * día anterior: grabado el martes a las 02:49, "mañana" es el martes, no el miércoles.
     */
    private fun referenceDay(recordedAt: Long): LocalDate {
        val t = java.time.Instant.ofEpochMilli(recordedAt).atZone(java.time.ZoneId.systemDefault())
        return if (t.hour < 5) t.toLocalDate().minusDays(1) else t.toLocalDate()
    }

    /** null si el modelo no devolvió un JSON válido (entonces se usa el camino de texto libre). */
    fun extract(ctx: Context, text: String, language: String, recordedAt: Long = System.currentTimeMillis()): Notes? {
        val raw = LocalAi.generate(
            ctx, prompt(language, referenceDay(recordedAt)), "Voice note transcript (may contain recognition mistakes):\n\"\"\"\n$text\n\"\"\"",
            maxTokens = MAX_TOKENS, s = Sampling.NOTES, quality = true, grammar = GRAMMAR
        )
        return try { placesSaid(sameDayFix(parse(raw), text), text) } catch (e: Exception) {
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
            a.optJSONObject(i)?.let { Event(it.optString("title").trim(), it.optString("start").trim(), cleanPlace(it.optString("place"))) } } }
            ?.filter { it.title.isNotEmpty() && it.start.isNotEmpty() } ?: emptyList()
        // Una salida que ya está en Citas no se repite como tarea: mismo día y casi las mismas palabras
        // ("Ir a ver a X" / "Ver a X").
        val dedupTasks = tasks.filter { t ->
            events.none { e -> sameDay(t.due, e.start) && similar(t.title, e.title) }
        }
        val items = strs(j.optJSONArray("items")).map(::cleanItem).filter { it.isNotEmpty() }
        // Un punto que solo repite la lista ("Las compras incluyen A, B, C") sobra.
        val points = strs(j.optJSONArray("points")).map(::firstPerson)
            .filter { p -> items.count { p.contains(it.substringAfter(' ').ifBlank { it }, ignoreCase = true) } < 2 }
            // Ni un punto que repite una tarea o una cita ("El gimnasio es a las 4" con "Ir al gimnasio — 16:00").
            .filter { p -> dedupTasks.none { similar(p, it.title) } && events.none { similar(p, it.title) } }
        var important = firstPerson(j.optString("important").trim())
        // Si el modelo deja "important" vacío: lo más útil suele ser la primera cita o tarea.
        if (important.isEmpty()) important = events.firstOrNull()?.title ?: dedupTasks.firstOrNull()?.title ?: ""
        return Notes(
            important, firstPerson(j.optString("summary").trim()), points,
            items, dedupTasks.map { it.copy(title = shortenList(firstPerson(it.title), items)) },
            events.map { it.copy(title = firstPerson(it.title)) }
        )
    }

    /** "Ir al mercado a comprar peras, manzanas, ajo…" → "Ir al mercado a comprar (ver lista)" si repite 3+ cosas de la lista. */
    private fun shortenList(title: String, items: List<String>): String {
        val names = items.map { it.substringAfter(' ').takeIf { n -> it.first().isDigit() } ?: it }
        val hits = names.mapNotNull { n -> title.indexOf(n, ignoreCase = true).takeIf { it >= 0 } }
        if (hits.size < 3) return title
        val head = title.substring(0, hits.min()).trimEnd(' ', ',', ':')
        return if (head.length < 4) title else "$head (ver lista)"
    }

    /** "puerros: no cantidad", "manzanas (sin cantidad)", "ajo - N/A" → "puerros", "manzanas", "ajo". */
    private val NO_QTY = Regex(
        "\\s*[:(\\-–—,]?\\s*(no|sin) (cantidad|especificar|especificad[oa]|indicad[oa])\\)?\\.?\\s*$|\\s*[:(\\-–—]\\s*(n/?a|none|no quantity|\\?+)\\)?\\s*$",
        RegexOption.IGNORE_CASE
    )
    private fun cleanItem(s: String) = s.replace(NO_QTY, "").trim().trimEnd(':', ',', '-').trim()

    /** El modelo rellena el lugar con "no especificado" aunque se le pida dejarlo vacío. */
    private val NO_PLACE = Regex("^(no (especificad[oa]|indicad[oa]|mencionad[oa]|se (sabe|indica|menciona|especifica))|desconocid[oa]|sin (lugar|especificar)|ninguno|n/?a|none|unknown|not specified|-+|…|\\.\\.\\.)\\.?$", RegexOption.IGNORE_CASE)
    private fun cleanPlace(s: String) = s.trim().let { if (NO_PLACE.matches(it)) "" else it }

    private val FILLER = setOf("ir", "a", "al", "la", "el", "los", "las", "de", "del", "con", "y", "en", "un", "una", "mi", "su")
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in FILLER }.toSet()
    private fun similar(a: String, b: String): Boolean {
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return false
        val common = x.intersect(y).size
        return common > 0 && common * 2 >= minOf(x.size, y.size)
    }
    private fun sameDay(due: String, start: String) = due.isEmpty() || due.take(10) == start.take(10)

    /**
     * "…y todo eso en un día / dentro de un día / el mismo día": todos los planes van el mismo día
     * (el primero que salga). El modelo lo lee como "un día después" y manda el último plan al día siguiente.
     */
    private val ALL_ONE_DAY = Regex(
        "\\btodo (eso|esto|ello)?\\s*(en|dentro de|durante) (un|el mismo) (solo )?d[ií]a\\b|\\b(todo )?el mismo d[ií]a\\b|\\ball (of it|that)? ?(in|on) (one|the same) day\\b",
        RegexOption.IGNORE_CASE
    )
    private fun sameDayFix(n: Notes, text: String): Notes {
        if (!ALL_ONE_DAY.containsMatchIn(text)) return n
        val day = (n.tasks.map { it.due } + n.events.map { it.start })
            .filter { it.length >= 10 }.minOrNull()?.take(10) ?: return n
        fun move(d: String) = if (d.length >= 10) day + d.drop(10) else d
        return n.copy(
            tasks = n.tasks.map { it.copy(due = move(it.due)) },
            events = n.events.map { it.copy(start = move(it.start)) }
        )
    }

    /** Un lugar con alguna palabra que no se dijo ("casa de la novia" sin decir "casa") se lo inventa el modelo: fuera. */
    private fun placesSaid(n: Notes, text: String): Notes {
        val said = words(text)
        return n.copy(events = n.events.map { e ->
            val w = words(e.place).filter { it.length > 3 }
            if (e.place.isNotEmpty() && w.any { it !in said }) e.copy(place = "") else e
        })
    }

    // ---------- Guardar / recuperar la extracción (Runa 1.0.5) ----------
    fun toJson(n: Notes): String = JSONObject().apply {
        put("important", n.important); put("summary", n.summary)
        put("points", JSONArray(n.points)); put("items", JSONArray(n.items))
        put("tasks", JSONArray(n.tasks.map { JSONObject().put("title", it.title).put("due", it.due) }))
        put("events", JSONArray(n.events.map { JSONObject().put("title", it.title).put("start", it.start).put("place", it.place) }))
    }.toString()

    fun fromJson(s: String): Notes? = try { parse(s) } catch (_: Exception) { null }

    /** 1 = Resumen, 2 = Análisis. */
    fun render(n: Notes, task: Int, language: String): String? =
        if (task == 1) renderSummary(n, language) else renderAnalysis(n, language)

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
    // El modelo pequeño escribe "Tiene que…", "Irá…", "su novia" aunque se le pida primera persona.
    // Solo se cambian arranques de frase (que siempre son la persona que graba) y "su" ante familia/pareja.
    private val VERB_START = listOf(
        "Tiene" to "Tengo", "Tendrá" to "Tendré", "Va a" to "Voy a", "Irá" to "Iré", "Debe" to "Debo",
        "Necesita" to "Necesito", "Quiere" to "Quiero", "Planea" to "Planeo", "Hará" to "Haré",
        "Piensa" to "Pienso"
    )
    private val SENT_START = Regex("(^|[.!?]\\s+)(${VERB_START.joinToString("|") { Regex.escape(it.first) }})\\b")
    private val FAMILY = Regex(
        "\\b([Ss]u)(s?) (novia|novio|pareja|mujer|marido|madre|padre|mam[aá]|pap[aá]|hermana|hermano|hija|hijo|abuela|abuelo|t[ií]a|t[ií]o|prima|primo|familia|suegra|suegro|jefe|jefa)\\b"
    )
    private fun firstPerson(s: String): String {
        val t0 = s.replace(THIRD_PERSON, "").trim()
        var t = if (t0.isEmpty()) s else t0.replaceFirstChar { it.uppercase() }
        t = SENT_START.replace(t) { m ->
            val to = VERB_START.first { it.first == m.groupValues[2] }.second
            m.groupValues[1] + to
        }
        t = FAMILY.replace(t) { m -> (if (m.groupValues[1] == "Su") "Mi" else "mi") + m.groupValues[2] + " " + m.groupValues[3] }
        return t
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
