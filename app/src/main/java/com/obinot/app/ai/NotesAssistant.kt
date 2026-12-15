package com.obinot.app.ai

import android.content.Context
import com.obinot.app.data.NoteEntity
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Runa 1.0.4 — "Pregunta a tus notas" (chat general).
 *
 * El código hace lo que no puede fallar: entender fechas ("el martes pasado", "esta semana"),
 * buscar las notas que hablan de lo preguntado y elegir unas pocas. El modelo solo redacta la
 * respuesta con esas notas delante y dice de cuáles lo ha sacado ([1], [2]…).
 */
object NotesAssistant {

    data class Answer(val text: String, val sources: List<NoteEntity>)
    data class Turn(val question: String, val answer: String)

    private const val MAX_NOTES = 8
    private const val CONTEXT_CHARS = 9000
    private const val PER_NOTE_CHARS = 1400

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val es = Locale("es", "ES")

    // ---------- Fechas ----------
    private data class Range(val from: LocalDate, val to: LocalDate, val label: String)

    private val DAYS = mapOf(
        "lunes" to DayOfWeek.MONDAY, "martes" to DayOfWeek.TUESDAY, "miercoles" to DayOfWeek.WEDNESDAY,
        "jueves" to DayOfWeek.THURSDAY, "viernes" to DayOfWeek.FRIDAY, "sabado" to DayOfWeek.SATURDAY,
        "domingo" to DayOfWeek.SUNDAY
    )
    private val MONTHS = listOf(
        "enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
        "septiembre", "octubre", "noviembre", "diciembre"
    )

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

    /** Fechas típicas en español. null = la pregunta no habla de ninguna fecha. */
    private fun dateRange(q: String, today: LocalDate): Range? {
        val t = norm(q)
        fun day(d: LocalDate, label: String) = Range(d, d, label)
        Regex("hace (\\d{1,2}) dias?").find(t)?.let {
            val n = it.groupValues[1].toLong(); return day(today.minusDays(n), "hace $n días")
        }
        if ("anteayer" in t || "antes de ayer" in t) return day(today.minusDays(2), "anteayer")
        if (Regex("\\bayer\\b").containsMatchIn(t)) return day(today.minusDays(1), "ayer")
        if (Regex("\\bhoy\\b").containsMatchIn(t)) return day(today, "hoy")
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        if ("semana pasada" in t) return Range(monday.minusWeeks(1), monday.minusDays(1), "la semana pasada")
        if ("esta semana" in t) return Range(monday, today, "esta semana")
        if ("mes pasado" in t) {
            val first = today.withDayOfMonth(1).minusMonths(1)
            return Range(first, first.withDayOfMonth(first.lengthOfMonth()), "el mes pasado")
        }
        if ("este mes" in t) return Range(today.withDayOfMonth(1), today, "este mes")
        // "el 7 de diciembre", "7 de dic"
        Regex("\\b(\\d{1,2}) de (${MONTHS.joinToString("|") { it.take(3) }})[a-z]*").find(t)?.let {
            val d = it.groupValues[1].toInt()
            val m = MONTHS.indexOfFirst { mo -> mo.startsWith(it.groupValues[2]) } + 1
            runCatching {
                var date = LocalDate.of(today.year, m, d)
                if (date.isAfter(today)) date = date.minusYears(1)
                return day(date, date.format(DateTimeFormatter.ofPattern("d 'de' MMMM", es)))
            }
        }
        // "el martes", "el martes pasado": el último martes antes de hoy
        for ((name, dow) in DAYS) {
            if (Regex("\\b$name\\b").containsMatchIn(t)) {
                val d = today.with(TemporalAdjusters.previous(dow))
                return day(d, "el $name ${d.format(DateTimeFormatter.ofPattern("d MMM", es))}")
            }
        }
        return null
    }

    // ---------- Búsqueda ----------
    /**
     * Palabras que dicen QUÉ sacar ("¿qué tengo pendiente?"), no DE QUÉ tema: no se buscan en el
     * texto (si no, "pendiente" solo encuentra notas que dicen "pendiente"). Con ellas se miran
     * las notas recientes y se pide al modelo que liste tareas, planes y citas.
     */
    private val INTENT_WORDS = (
        "pendiente pendientes tarea tareas hacer hecho plan planes cita citas agenda recordar recordatorio " +
        "apuntado apunte quedado quede organizar toca tocaba falta faltan"
        ).split(" ").toSet()
    private fun asksForTasks(q: String) = norm(q).split(Regex("[^a-z0-9ñ]+")).any { it in INTENT_WORDS }

    private val STOP = (
        "a al algo algun alguna como con cual cuales cuando de del dije dijo donde el ella ellos en entre era es esa ese " +
        "eso esta estaba este esto fue fueron grabe grabado ha habia hace hay la las le les lo los mas me mi mis muy nada " +
        "ni no nos nota notas o para pero por que quien se sea segun ser si sin sobre su sus te tengo tenia tiene todo " +
        "tu tus un una uno unos y ya yo hoy ayer semana mes pasado pasada este esta dime dame hazme haz escribe resume " +
        "resumen cosas cosa algo cuanto cuantos cuanta"
        ).split(" ").toSet() + DAYS.keys + MONTHS + INTENT_WORDS


    private fun keywords(q: String): List<String> =
        norm(q).split(Regex("[^a-z0-9ñ]+")).filter { it.length >= 3 && it !in STOP }.distinct()

    private fun noteText(n: NoteEntity): String {
        val summary = n.summary?.replace(Regex("<!--BINOT_META:.*?-->"), "")?.trim().orEmpty()
        return listOf(n.title, summary, n.rawText).joinToString("\n")
    }

    /** Puntuación simple: cada palabra clave (o su raíz de 5 letras) que aparece en la nota suma. */
    private fun score(n: NoteEntity, kws: List<String>): Int {
        if (kws.isEmpty()) return 0
        val t = norm(noteText(n))
        return kws.sumOf { k ->
            val stem = if (k.length > 5) k.take(5) else k
            val hits = Regex("\\b${Regex.escape(stem)}").findAll(t).count()
            if (hits == 0) 0 else 3 + minOf(hits, 5) + (if (norm(n.title).contains(stem)) 4 else 0)
        }
    }

    private fun localDate(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private fun pick(ctx: Context, question: String, notes: List<NoteEntity>, today: LocalDate): Pair<List<NoteEntity>, Range?> {
        val range = dateRange(question, today)
        val kws = keywords(question)
        var pool = notes.filter { it.rawText.isNotBlank() && it.rawText != com.obinot.app.utils.AudioRecorderManager.PENDING_TRANSCRIPTION &&
            it.title != "[[BINOT_SYSTEM_LABELS]]" }
        if (range != null) pool = pool.filter { localDate(it.timestamp) in range.from..range.to }
        val scored = pool.map { it to score(it, kws) }
        // Runa 1.0.5: búsqueda por significado (si está el modelo). Se mezcla con las palabras clave:
        // el significado encuentra lo dicho con otras palabras; las palabras exactas siguen pesando.
        val sims = if (pool.size > 1) NoteEmbeddings.similarities(ctx, question, pool) else null
        if (sims != null) {
            val maxKw = scored.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
            val hybrid = scored.map { (n, kw) -> n to (0.65f * (sims[n.id] ?: 0f) + 0.35f * kw / maxKw) }
                .sortedByDescending { it.second }
            val best = hybrid.firstOrNull()?.second ?: 0f
            // Las que se acercan a la mejor; si ninguna se parece (pregunta muy general), las recientes.
            // "¿Qué tengo pendiente?" es general: no se recorta por parecido, solo se ordena.
            val broad = norm(question).split(Regex("[^a-z0-9ñ]+")).any { it in INTENT_WORDS }
            val good = if (broad) hybrid.map { it.first }
                else hybrid.filter { it.second >= best - 0.12f && it.second > 0.25f }.map { it.first }
            android.util.Log.i("OL-notes", "significado: mejor=%.2f, %d notas cercanas".format(best, good.size))
            if (good.isNotEmpty()) return good.take(MAX_NOTES) to range
        }
        val chosen = when {
            // Hay palabras que buscar y alguna nota las tiene: las más relevantes.
            kws.isNotEmpty() && scored.any { it.second > 0 } ->
                scored.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
            // Solo fecha ("¿qué grabé ayer?"), o nada encontrado: las más recientes del rango/total.
            else -> pool.sortedByDescending { it.timestamp }
        }
        return chosen.take(MAX_NOTES) to range
    }

    // ---------- Respuesta ----------
    private fun fmtDate(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM, HH:mm", es))

    fun answer(ctx: Context, question: String, allNotes: List<NoteEntity>, history: List<Turn>, language: String): Answer {
        LocalAi.cancelRequested = false
        val today = LocalDate.now(zone)
        val (chosen, range) = pick(ctx, question, allNotes, today)
        if (chosen.isEmpty()) {
            return Answer(
                if (range != null) "No tengo ninguna nota de ${range.label}." else "Todavía no tienes notas con texto.",
                emptyList()
            )
        }
        val ctxText = StringBuilder()
        val used = ArrayList<NoteEntity>()
        for (n in chosen) {
            // Lo que se DIJO manda: si la transcripción cabe, se usa ella (un resumen viejo o
            // mal hecho no contamina la respuesta). En notas largas, el resumen.
            val raw = n.rawText.removePrefix(com.obinot.app.utils.AudioRecorderManager.PHONE_TRANSCRIPTION_MARKER).trim()
            val body = if (raw.length <= PER_NOTE_CHARS) raw
                else n.summary?.replace(Regex("<!--BINOT_META:.*?-->"), "")?.trim()?.takeIf { it.isNotBlank() } ?: raw
            val block = "[${used.size + 1}] \"${n.title.ifBlank { "Sin título" }}\" — ${fmtDate(n.timestamp)}\n" +
                body.take(PER_NOTE_CHARS) + "\n\n"
            if (ctxText.length + block.length > CONTEXT_CHARS && used.isNotEmpty()) break
            ctxText.append(block); used += n
        }
        val todayStr = today.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'de' yyyy", es))
        val system = """You are the assistant of a voice-notes app. You answer questions about the person's OWN notes.
Today is $todayStr.
Rules:
- Use ONLY the notes given below. If they don't contain the answer, say so plainly in one sentence. Never invent facts, names, dates or quantities.
- After each fact, cite the note it comes from with its number in brackets, like [1] or [2].
- Talk to the person as "tú" (second person): their notes are things THEY said.
- If they ask you to write something (an email, a message, a list), write it ready to copy, using only facts from the notes.
- If they ask what is pending or what they have to do, go through EVERY note and list each task, plan, purchase or appointment it contains, with its day and time if the note gives them. Only things to be done: not comments or feelings.
- Be brief and direct. Use short lists when it helps.
- Write in $language."""
        val hist = history.takeLast(2).joinToString("\n") { "Previous question: ${it.question}\nPrevious answer: ${it.answer.take(400)}" }
        val user = buildString {
            append("Notes:\n\n").append(ctxText)
            if (hist.isNotBlank()) append("\n").append(hist).append("\n")
            append("\nQuestion: ").append(question)
        }
        android.util.Log.i("OL-notes", "pregunta: ${used.size} notas, ${ctxText.length} letras de contexto")
        LocalAi.statusListener?.invoke("Leyendo ${used.size} ${if (used.size == 1) "nota" else "notas"} y escribiendo la respuesta…")
        val out = LocalAi.generate(ctx, system, user, maxTokens = 700, s = Sampling(0.3f, 0.85f, 20, 0f), quality = true)
            .replace(Regex("(?m)^#+\\s*"), "").trim()
        val cited = Regex("\\[(\\d{1,2})]").findAll(out).mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in 1..used.size }.distinct().map { used[it - 1] }.toList()
        return Answer(out, cited.ifEmpty { used.take(3) })
    }
}
