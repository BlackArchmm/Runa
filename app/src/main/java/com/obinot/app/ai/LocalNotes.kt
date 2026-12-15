package com.obinot.app.ai

import android.content.Context
import android.util.Log

/**
 * Procesado de notas pensado para modelos PEQUEÑOS en el móvil (Runa, paso 5).
 *
 * Los prompts de Obinot están hechos para Gemini/GPT-OSS 120B: ~1000 tokens de reglas
 * (LaTeX, Mermaid, química) y "secciones obligatorias". Un 2B obedece "rellenando":
 * inventa frases que el usuario no dijo y una nota de 30 palabras sale más larga que el
 * original. Aquí:
 *
 *   1. Regla nº 1: usar SOLO lo que está en la transcripción. Nada de interpretar.
 *   2. Longitud proporcional: notas cortas → salida corta, sin secciones.
 *   3. Notas largas → map-reduce por trozos que caben en la ventana de 8192 tokens.
 */
object LocalNotes {
    private const val TAG = "OL-notes"

    /** ~1.500 tokens por trozo en español: deja sitio al prompt y a la salida. */
    private const val CHUNK_CHARS = 5_000
    /** Hasta aquí se procesa de una vez (≈ 2.500 tokens de entrada). */
    private const val SINGLE_PASS_CHARS = 8_500
    /** Por debajo de esto no hay nada que resumir ni analizar: solo se ordena. */
    private const val SHORT_NOTE_WORDS = 60

    private const val GROUND_RULES = """RULES (most important first):
1. Use ONLY information that is explicitly in the transcript. NEVER add ideas, interpretations, motives, conclusions or details the speaker did not say.
2. Keep negations and conditions EXACTLY ("without X we cannot do Y" must stay "without X we cannot do Y"). Never invert or soften the meaning.
3. Prefer the speaker's OWN words and short phrases from the transcript instead of paraphrasing: rewording is where meaning gets lost. Do not label points with categories and never comment on what is missing.
4. Do not add qualifiers the speaker did not use (e.g. "individual", "important", "fundamental"). Do not exaggerate. Keep the speaker's tone.
5. Output ONLY the result. No greetings, no comments, no explanations, no quotes around it.
6. No tables. No main title (#): the note already has a title.
7. Ignore words cut off by the recording (e.g. "open the cla... ..."): omit incomplete fragments instead of copying them."""

    /** Para el 4B: reformula con sus palabras y puede sacar conclusiones con sentido. */
    private const val GROUND_RULES_FLUENT = """RULES (most important first):
1. Use ONLY information that is explicitly in the transcript. NEVER add ideas, interpretations, motives, conclusions or details the speaker did not say.
2. Keep negations and conditions EXACTLY ("without X we cannot do Y" must stay "without X we cannot do Y"). Never invert or soften the meaning.
3. Write in your own clear, concise words (short sentences), keeping negations exact. You may add a brief, sensible connection or takeaway when it clearly follows from what was said (e.g. "In short, ..."), but NEVER add facts, names, dates, events or opinions that were not said. Do not label points with categories and never comment on what is missing.
4. Do not add qualifiers the speaker did not use (e.g. "individual", "important", "fundamental"). Do not exaggerate. Keep the speaker's tone.
5. Output ONLY the result. No greetings, no comments, no explanations, no quotes around it.
6. No tables. No main title (#): the note already has a title.
7. Ignore words cut off by the recording (e.g. "open the cla... ..."): omit incomplete fragments instead of copying them."""

    /** Ordenar: 0,4 + presence 0,3. Más bajo (0,1) provocó bucles de repetición con el 2B. */
    private val TIDY_SAMPLING = Sampling(0.4f, 0.85f, 20, 0.3f)

    /** Callback de progreso del procesado en curso (lo pone process()). */
    @Volatile private var status: (String) -> Unit = {}

    /** true si Resumir/Analizar van a usar el 4B (sabe reformular sin invertir el sentido). */
    private fun fluent(ctx: Context): Boolean =
        LocalModels.textModelFor(ctx, quality = true).rank >= LocalModels.QWEN_4B.rank

    private fun rules(ctx: Context) = if (fluent(ctx)) GROUND_RULES_FLUENT else GROUND_RULES

    /** Algo más de libertad al reformular con el 4B; casi determinista con los pequeños. */
    private fun qualitySampling(ctx: Context) = if (fluent(ctx)) Sampling(0.35f, 0.85f, 20, 0.0f) else Sampling.NOTES

    /**
     * @param task 0 ordenar, 1 resumir, 2 analizar (mismos índices que Obinot).
     * @param format 0 párrafos, 1 viñetas.
     */
    fun process(
        ctx: Context, raw: String, language: String, task: Int, format: Int,
        onStatus: (String) -> Unit = {},
        /** Cuándo se grabó la nota: las fechas relativas ("mañana") se resuelven respecto a ese día. */
        recordedAt: Long = System.currentTimeMillis(),
        /** Runa 1.0.5: recibe la extracción estructurada para guardarla (Resumen y Análisis salen de ella). */
        onStructured: (StructuredNotes.Notes) -> Unit = {}
    ): String {
        LocalAi.cancelRequested = false
        status = onStatus
        val text = raw.trim().replace(STUTTER, "$1")
        val words = wordCount(text)
        Log.i(TAG, "process: task=$task format=$format words=$words chars=${text.length}")

        // Nota corta: resumir/analizar 30 palabras solo invita a inventar.
        if (task != 0 && LocalModels.shortNotesTidyOnly(ctx) && words < LocalModels.shortNoteWords(ctx)) {
            val out = clean(tidy(ctx, text, language, format, short = true))
            return if (LocalModels.shortNoteNotice(ctx))
                "> 📝 ${shortNotice(language, words)}\n\n$out" else out
        }
        if (words < SHORT_NOTE_WORDS && task == 0) return clean(tidy(ctx, text, language, format, short = true))
        // Resumir/Analizar: primero el modo estructurado (campos JSON con gramática, como Open Essential).
        if (task != 0 && words >= MIN_WORDS_TO_SUMMARIZE && text.length <= SINGLE_PASS_CHARS) {
            status(if (task == 1) "Resumiendo…" else "Analizando…")
            val notes = StructuredNotes.extract(ctx, text, language, recordedAt)
            notes?.let(onStructured)
            val md = notes?.let {
                if (task == 1) StructuredNotes.renderSummary(it, language) else StructuredNotes.renderAnalysis(it, language)
            }
            if (md != null) return md
            Log.w(TAG, "modo estructurado sin resultado: se usa el de texto libre")
        }
        // Nota corta con Resumir/Analizar: versión breve y atada al texto (o solo ordenar si es casi nada).
        if (task != 0 && words < LocalModels.shortNoteWords(ctx)) {
            if (words < MIN_WORDS_TO_SUMMARIZE) return clean(tidy(ctx, text, language, format, short = true))
            return clean(if (task == 1) summarizeShort(ctx, text, language, format, words)
                         else analyzeShort(ctx, text, language, format, words))
        }

        val out = when (task) {
            1 -> summarize(ctx, text, language, format, words)
            2 -> analyze(ctx, text, language, format, words)
            else -> tidy(ctx, text, language, format, short = false)
        }
        return clean(out)
    }

    /** Quita lo que el modelo pequeño cuela aunque se le pida que no: títulos "#" y comillas envolventes. */
    private fun clean(s: String): String {
        val seen = HashSet<String>()
        var dropped = 0
        val out = s.lines()
            .filterNot { it.trimStart().startsWith("# ") }
            .filter { line ->
                // Anti-bucle: una línea con contenido que ya apareció se descarta.
                val key = line.trim().trimStart('-', '*', '•', ' ').lowercase().replace(Regex("\\s+"), " ")
                if (key.length < 12) true else if (seen.add(key)) true else { dropped++; false }
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .removeSurrounding("\"")
            .trim()
        if (dropped > 0) Log.w(TAG, "clean: $dropped líneas repetidas eliminadas (bucle del modelo)")
        return dropEmptySections(out)
    }

    /** Quita los "## Título" que se quedan sin contenido (el modelo a veces deja "Decisiones" vacío). */
    private val PLACEHOLDER = Regex(
        """^[-*•\s]*(no hay|no se (menciona|indica|especifica|dice)|ninguna?\b|sin (decisiones|tareas)|none\b|no explicit|there (are|is) no|n/?a\b|nenhum|aucun|nessun|keine)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Quita los "## Título" sin contenido real: vacíos o con un relleno tipo
     * "No hay decisiones explícitas" (el modelo lo escribe aunque se le pida omitir la sección).
     */
    private fun dropEmptySections(s: String): String {
        val out = ArrayList<String>()
        var heading: String? = null
        val body = ArrayList<String>()
        fun flush() {
            val real = body.filter { it.isNotBlank() }
            val empty = real.isEmpty() || real.all { PLACEHOLDER.containsMatchIn(it.trim()) }
            if (heading != null) { if (!empty) { out += heading!!; out += body } }
            else out += body
            body.clear()
        }
        for (l in s.lines()) {
            if (l.trimStart().startsWith("## ")) { flush(); heading = l } else body += l
        }
        flush()
        return out.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** "no no faltaban", "superpoderes superpoderes": palabras repetidas por titubeo confunden al modelo. */
    private val STUTTER = Regex("""\b(\p{L}+)(?:[\s,]+\1\b)+""", RegexOption.IGNORE_CASE)

    private fun shortNotice(language: String, words: Int): String = when {
        language.startsWith("Spanish", true) -> "Nota corta ($words palabras): solo se ha ordenado, para no inventar."
        language.startsWith("Catalan", true) -> "Nota curta ($words paraules): només s'ha ordenat, per no inventar."
        language.startsWith("Portuguese", true) -> "Nota curta ($words palavras): apenas organizada, para não inventar."
        language.startsWith("French", true) -> "Note courte ($words mots) : seulement mise en forme, pour ne rien inventer."
        language.startsWith("Italian", true) -> "Nota breve ($words parole): solo riordinata, per non inventare."
        language.startsWith("German", true) -> "Kurze Notiz ($words Wörter): nur geordnet, um nichts zu erfinden."
        else -> "Short note ($words words): only tidied up, to avoid inventing content."
    }

    // ---------- Ordenar ----------
    private fun tidy(ctx: Context, text: String, language: String, format: Int, short: Boolean): String {
        val layout = when {
            short -> "Return one short paragraph. No headings, no lists."
            format == 1 -> "Use bullet points ('- '): one bullet per sentence or idea of the speaker, in the original order. Never repeat a bullet. Add '## ' subheadings only if the topic clearly changes."
            else -> "Use short paragraphs. Add '## ' subheadings only if the topic clearly changes."
        }
        val system = """You clean up voice-note transcripts for a notes app.
Task: fix punctuation, capitalization and obvious speech-to-text mistakes, and remove filler words and false starts. Keep ALL the content and the speaker's own words. The result must be about the same length as the input, never longer.
$layout
Write in $language.
${LocalModels.vocabularyHint(ctx)}

$GROUND_RULES"""
        val parts = splitChunks(text, CHUNK_CHARS)
        return parts.mapIndexed { i, part ->
            status(if (parts.size > 1) "Ordenando (parte ${i + 1} de ${parts.size})…" else "Ordenando…")
            // Límite proporcional: ordenar no debe escribir mucho más que lo dicho (≈ 3 caracteres/token
            // en español, +25 % de margen). Evita que un bucle de repetición llene 2048 tokens.
            val budget = (part.length / 2.4).toInt().plus(64).coerceIn(96, 2048)
            LocalAi.generate(
                ctx, system, "Transcript:\n$part", maxTokens = budget,
                // Algo de temperatura y un freno de repetición suave: a 0,1 el modelo se "engancha".
                s = TIDY_SAMPLING, quality = !short
            ).trim()
        }.joinToString("\n\n")
    }

    // ---------- Resumir ----------
    private fun summarize(ctx: Context, text: String, language: String, format: Int, words: Int): String {
        val size = when {
            words < 200 -> "2-4 short points (about 40% of the original length)"
            words < 600 -> "4-6 short points or 2 short paragraphs (about 30% of the original length)"
            else -> "about 20-25% of the original length"
        }
        val layout = if (format == 1)
            "Use bullet points ('- '). Group them under '## ' subheadings only if there are several clearly different topics."
        else
            "Use short paragraphs. Add '## ' subheadings only if there are several clearly different topics."

        val finalSystem = """You summarize voice notes for a notes app.
Task: write a SHORT summary with the most important ideas of the narration, so someone can read it instead of listening to the recording. Keep only what matters, in the same order; drop repetitions, filler and minor details, and keep any concrete detail that was said (things to do, names, dates, numbers). Keep the people the speaker names (only those), when it happened if said, and the speaker's final conclusion or message if there is one. Keep the person exactly as spoken: 'I' stays 'I' (never turn it into 'we', and never write 'the speaker'), and mention only people the speaker actually names. Choose the most useful shape for what was said: if it is mainly a list (things to buy, bring or do), output a clean list with the quantity first on each line, grouped under a short label per purpose when there are several purposes; otherwise give the key ideas and the speaker's conclusion.  You may join related ideas and add short connecting words ("so", "because", "also") so it reads naturally, but every fact must come from the transcript. Length: $size.
$layout
Write in $language.

${rules(ctx)}"""

        if (text.length <= SINGLE_PASS_CHARS) {
            status("Resumiendo…")
            return LocalAi.generate(ctx, finalSystem, "Transcript:\n$text", maxTokens = 900, s = qualitySampling(ctx), quality = true).trim()
        }
        // Map: notas parciales de cada trozo. Reduce: resumen final a partir de ellas.
        val notes = mapChunks(ctx, text, language,
            "List the most important points of this part of the transcript as short bullet points, reusing the speaker's own words.")
        status("Uniendo el resumen…")
        return LocalAi.generate(
            ctx, finalSystem,
            "These are notes taken from consecutive parts of one long voice note. Merge them into the final summary, removing repetitions:\n\n$notes",
            maxTokens = 1200, s = qualitySampling(ctx), quality = true
        ).trim()
    }

    // ---------- Notas cortas ----------
    /** Menos de esto no hay nada que resumir: solo se ordena. */
    private const val MIN_WORDS_TO_SUMMARIZE = 8

    /** Límite de tokens ligado al texto: un resumen corto no puede ocupar más que la nota. */
    private fun shortBudget(words: Int) = (words * 1.6).toInt().plus(32).coerceIn(48, 200)

    private fun summarizeShort(ctx: Context, text: String, language: String, format: Int, words: Int): String {
        val layout = if (format == 1) "Use bullet points ('- '), as few as possible." else "Write 1 or 2 short sentences, or a short list if it is a list of items."
        val system = """You summarize very short voice notes for a notes app.
Task: make the note more useful than the raw transcript: the main idea first, then the concrete details (what, how many, for what, when). Choose the most useful shape for what was said: if it is mainly a list (things to buy, bring or do), output a clean list with the quantity first on each line, grouped under a short label per purpose when there are several purposes; otherwise give the key ideas and the speaker's conclusion. Keep the person exactly as spoken: 'I' stays 'I' (never turn it into 'we', and never write 'the speaker'), and mention only people the speaker actually names. Do not add context, explanations, advice or conclusions that were not said; if the note is just one idea, write just that idea.
$layout No '##' headings.
Write in $language.

$GROUND_RULES"""
        status("Resumiendo…")
        return LocalAi.generate(ctx, system, "Transcript:\n$text", maxTokens = shortBudget(words), s = Sampling.NOTES, quality = true).trim()
    }

    private fun analyzeShort(ctx: Context, text: String, language: String, format: Int, words: Int): String {
        val (hMain, _, hTask, _, hKey) = headings(language)
        val system = """You analyze very short voice notes for a notes app.
Task: write ONLY these sections, using EXACTLY these headings:
## $hKey
ONE sentence with the single most important thing in the note.
## $hMain
Bullet points ('- ') with the concrete details (items with quantities, what, for what, when). Choose the most useful shape for what was said: if it is mainly a list (things to buy, bring or do), use a clean list with the quantity first on each line, grouped under a short label per purpose when there are several purposes; otherwise give the key ideas and the speaker's conclusion. 
## $hTask
ONLY if the speaker explicitly says something must be done; otherwise OMIT this section entirely.
Nothing else: no other sections, no tone, no advice, no context that was not said. Keep the person exactly as spoken: 'I' stays 'I' (never turn it into 'we', and never write 'the speaker'), and mention only people the speaker actually names. 
Write in $language.

$GROUND_RULES"""
        status("Analizando…")
        return LocalAi.generate(ctx, system, "Transcript:\n$text", maxTokens = shortBudget(words) + 48, s = Sampling.NOTES, quality = true).trim()
    }

    // ---------- Analizar ----------
    /** Encabezados ya traducidos: el 2B traducía "to-dos" como "a-todos". */
    private fun headings(language: String): List<String> = when {
        language.startsWith("Spanish", true) -> listOf("Puntos principales", "Decisiones", "Tareas", "Tono", "Lo más importante")
        language.startsWith("Catalan", true) -> listOf("Punts principals", "Decisions", "Tasques", "To", "El més important")
        language.startsWith("Portuguese", true) -> listOf("Pontos principais", "Decisões", "Tarefas", "Tom", "O mais importante")
        language.startsWith("French", true) -> listOf("Points principaux", "Décisions", "Tâches", "Ton", "L'essentiel")
        language.startsWith("Italian", true) -> listOf("Punti principali", "Decisioni", "Attività", "Tono", "La cosa più importante")
        language.startsWith("German", true) -> listOf("Hauptpunkte", "Entscheidungen", "Aufgaben", "Ton", "Das Wichtigste")
        else -> listOf("Main points", "Decisions", "Tasks", "Tone", "Key takeaway")
    }

    private fun analyze(ctx: Context, text: String, language: String, format: Int, words: Int): String {
        val bullets = if (format == 1) "bullet points ('- ')" else "short sentences or bullet points"
        val (hMain, hDec, hTask, hTone, hKey) = headings(language)
        val finalSystem = """You analyze voice notes for a notes app.
Task: write these sections with $bullets, using EXACTLY these headings, and OMIT any section that has no explicit content:
## $hKey
ONE sentence with the single most important thing in the note (what the speaker most needs to remember or do). Use only what was said. Do not copy it word for word into another section.
## $hMain
The 3-6 main ideas, grouping related sentences into one point (e.g. "hope, joy and positivity" in one point, not three). Do not repeat here what goes in the tasks section.
## $hDec
ONLY choices the speaker explicitly made or committed to ("I've decided", "we will", "I'm going to"). Opinions and general reflections are NOT decisions: if there are none, omit this section.
## $hTask
ONLY concrete actions the speaker says must be done (with who/when if said).
## $hTone
One short sentence, only if the tone is clear from the words.
Short transcript → short analysis. Never pad a section. Keep the person exactly as spoken: 'I' stays 'I' (never turn it into 'we', and never write 'the speaker'), and mention only people the speaker actually names. 
Write in $language.

${rules(ctx)}"""

        if (text.length <= SINGLE_PASS_CHARS) {
            status("Analizando…")
            return LocalAi.generate(ctx, finalSystem, "Transcript:\n$text", maxTokens = 1000, s = qualitySampling(ctx), quality = true).trim()
        }
        val notes = mapChunks(ctx, text, language,
            "From this part of the transcript, list as short bullet points: main points, decisions, and tasks (with who/when if said). Only what is explicitly said.")
        status("Uniendo el análisis…")
        return LocalAi.generate(
            ctx, finalSystem,
            "These are notes taken from consecutive parts of one long voice note. Merge them into the final analysis, removing repetitions:\n\n$notes",
            maxTokens = 1200, s = qualitySampling(ctx), quality = true
        ).trim()
    }

    private fun mapChunks(ctx: Context, text: String, language: String, instruction: String): String {
        val system = """You take notes from a part of a long voice-note transcript.
$instruction
Write in $language. Use ONLY what is explicitly said in this part. Output only the bullet points."""
        val parts = splitChunks(text, CHUNK_CHARS)
        Log.i(TAG, "map: ${parts.size} trozos")
        return parts.mapIndexed { i, part ->
            status("Leyendo parte ${i + 1} de ${parts.size}…")
            val out = LocalAi.generate(ctx, system, "Part ${i + 1} of ${parts.size}:\n$part", maxTokens = 500, s = Sampling.NOTES, quality = true).trim()
            "[Part ${i + 1}]\n$out"
        }.joinToString("\n\n")
    }

    // ---------- Título ----------
    /**
     * [quality] = usar el modelo grande (el mismo que usará Resumir/Analizar justo después): así no se
     * carga el 2B para el título y luego se descarga para cargar el 4B (ahorra una carga de modelo).
     */
    fun title(ctx: Context, text: String, quality: Boolean = false, language: String? = null): String? {
        // El modelo pequeño tiende a titular en inglés: se le dice el idioma y que use palabras de la nota.
        val lang = language ?: "the same language as the text"
        val system = """Write a title of 2 to 5 words for this voice note, written in $lang.
Build it from words that appear in the note itself; do not translate it. Use only what the text is about.
Output ONLY the title: no quotes, no final period, no emojis."""
        val out = LocalAi.generate(ctx, system, "Voice note:\n" + text.take(1500), maxTokens = 24, s = Sampling(0.2f, 0.8f, 20, 0f), quality = quality)
        return out.lineSequence().firstOrNull { it.isNotBlank() }
            ?.trim()?.trim('"', '\'', '«', '»', '*', '#', ' ')?.removeSuffix(".")
            ?.take(80)?.ifBlank { null }
    }

    // ---------- Utilidades ----------
    fun wordCount(s: String) = s.split(Regex("\\s+")).count { it.isNotBlank() }

    /** Trocea por frases (o saltos de línea) sin pasar de [max] caracteres por trozo. */
    fun splitChunks(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val sentences = text.split(Regex("(?<=[.!?…])\\s+|\\n+")).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        for (s in sentences) {
            if (s.length > max) { // frase gigante sin puntuación (Whisper a veces): cortar a lo bruto
                if (cur.isNotEmpty()) { out.add(cur.toString()); cur.clear() }
                s.chunked(max).forEach { out.add(it) }
                continue
            }
            if (cur.length + s.length + 1 > max) { out.add(cur.toString()); cur.clear() }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(s)
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }
}
