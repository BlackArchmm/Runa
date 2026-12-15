package com.obinot.app.ai

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Un fallo que el usuario puede leer. */
class AiException(val userMessage: String, cause: Throwable? = null) : Exception(userMessage, cause)

/** Ajustes de muestreo para una petición. */
data class Sampling(val temp: Float, val topP: Float, val topK: Int, val presencePenalty: Float) {
    companion object {
        /**
         * Ordenar / resumir / analizar: casi determinista y sin presence penalty, porque castiga
         * repetir palabras del texto original (Open Essential lo midió: con penalty el 0.8B
         * cambiaba palabras al copiar).
         */
        val NOTES = Sampling(0.1f, 0.8f, 20, 0.0f)
        /** Chat sobre la nota: algo más suelto. */
        val CHAT = Sampling(0.7f, 0.8f, 20, 0.5f)
    }
}

/**
 * IA 100% local de Obinot Local: un modelo de texto Qwen3.5 vía llama.cpp y un modelo de voz
 * Whisper vía whisper.cpp, ambos en la CPU del móvil. No se manda nada a ningún servicio online.
 *
 * Adaptado de LocalAi.kt de Open Essential (MIT): solo texto (sin visión), modelo elegible
 * desde Ajustes y contexto de 8192 tokens para transcripciones más largas.
 * Una petición a la vez; los motores de texto y voz nunca están cargados a la vez.
 */
object LocalAi {
    private const val TAG = "OL-ai"
    const val N_CTX = 8192

    private val lock = Any()
    @Volatile private var llama = 0L
    @Volatile private var llamaModelId: String? = null
    @Volatile private var llamaThreads = 0
    @Volatile private var whisper = 0L
    @Volatile private var whisperModelId: String? = null
    @Volatile private var busyHandle: Pair<Long, String> = 0L to ""

    /** Null si los motores pueden funcionar en este móvil; si no, el motivo. */
    val engineProblem: String? get() = NativeLlama.unavailable ?: NativeWhisper.unavailable

    fun textReady(ctx: Context) =
        LocalModels.ensureChecked(ctx).let { engineProblem == null } && LocalModels.isReady(LocalModels.selected(ctx, ModelKind.TEXT))

    fun speechReady(ctx: Context) =
        LocalModels.ensureChecked(ctx).let { engineProblem == null } && LocalModels.isReady(LocalModels.selected(ctx, ModelKind.SPEECH))

    fun busy(): Boolean = busyHandle.first != 0L

    // ---------- Progreso y cancelación (paso 8) ----------
    /** Recibe mensajes de estado ("Cargando modelo…") para mostrarlos en la nota. */
    @Volatile var statusListener: ((String) -> Unit)? = null

    /** Lo activa el botón Cancelar; corta la generación en curso y las siguientes del mismo procesado. */
    @Volatile var cancelRequested = false

    fun requestCancel() {
        cancelRequested = true
        cancel()
    }

    private fun checkCancelled() {
        if (cancelRequested) throw AiException("Cancelado.")
    }

    // ---------- Liberar RAM por inactividad ----------
    /** Tras este tiempo sin usar la IA, se descargan los modelos (~1,5-3 GB de RAM). */
    private const val IDLE_UNLOAD_MS = 90_000L
    @Volatile private var lastUse = 0L
    private var idleJob: Job? = null

    /** Marca uso y (re)programa la liberación automática de los motores. */
    private fun touch() {
        lastUse = SystemClock.elapsedRealtime()
        synchronized(this) {
            idleJob?.cancel()
            idleJob = LocalModels.scope.launch {
                delay(IDLE_UNLOAD_MS)
                if (!busy() && SystemClock.elapsedRealtime() - lastUse >= IDLE_UNLOAD_MS && (llama != 0L || whisper != 0L)) {
                    close()
                    Log.i(TAG, "modelos liberados tras ${IDLE_UNLOAD_MS / 1000} s sin uso; ${memLine()}")
                }
            }
        }
    }

    /**
     * Modo de proveedor que ven los ViewModels de Obinot: 0 Gemini, 1 Groq, 2 Dinámico y
     * [PROVIDER_LOCAL] = 3, que manda todo al motor del móvil. Si "Usar IA local" está
     * activado en Ajustes, gana siempre al modo de nube elegido.
     */
    const val PROVIDER_LOCAL = 3

    fun effectiveProvider(ctx: Context, cloudProvider: Int): Int =
        if (LocalModels.useLocal(ctx)) PROVIDER_LOCAL else cloudProvider

    /**
     * Hilos de CPU (automático). En móviles con 4 o más núcleos rápidos: todos menos 2, entre 2 y 6.
     * En chips de gama de entrada con solo 2 núcleos rápidos (p. ej. Dimensity 6300: 2×A76 + 6×A55),
     * meter 6 hilos hace que los lentos frenen a los rápidos: ahí se usan 4.
     */
    fun threads(ctx: Context): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        val chosen = LocalModels.threadsSetting(ctx)
        if (chosen > 0) return chosen.coerceIn(1, cores)
        return autoThreads()
    }

    /** Lo que usa "Auto" en este móvil (se calcula una vez). */
    fun autoThreads(): Int = autoThreadsValue
    private val autoThreadsValue: Int by lazy {
        val cores = Runtime.getRuntime().availableProcessors()
        val fast = fastCores()
        if (fast in 1..3) minOf(4, cores).coerceAtLeast(2) else (cores - 2).coerceIn(2, 6)
    }

    /**
     * Núcleos de eficiencia conocidos ("CPU part" de /proc/cpuinfo): Cortex-A35/A53/A55/A510/A520 y
     * los Kryo "Silver" de Qualcomm. Todo lo demás (A7x, X, Oryon…) cuenta como núcleo grande.
     */
    private val LITTLE_PARTS = setOf(0xd04, 0xd03, 0xd05, 0xd46, 0xd80, 0x801, 0x803, 0x805)

    /**
     * Núcleos grandes del chip (0 = no se sabe). Se mira el tipo de núcleo, no la frecuencia:
     * en gamas altas los 6 núcleos "de rendimiento" van algo más bajos que los 2 "prime" pero
     * son igual de grandes; en gamas de entrada (Dimensity 6300) los 6 son A55 de verdad.
     */
    fun fastCores(): Int = try {
        val parts = java.io.File("/proc/cpuinfo").readLines()
            .filter { it.startsWith("CPU part") }
            .mapNotNull { it.substringAfter(':').trim().removePrefix("0x").toIntOrNull(16) }
        val cores = Runtime.getRuntime().availableProcessors()
        if (parts.size == cores) parts.count { it !in LITTLE_PARTS }
        else {
            // Sin tipo por núcleo: por frecuencia, con margen amplio (los "de rendimiento" suelen ir al 75-80 %).
            val freqs = (0 until cores).mapNotNull { i ->
                java.io.File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").takeIf { it.canRead() }
                    ?.readText()?.trim()?.toLongOrNull()
            }
            val max = freqs.maxOrNull() ?: 0L
            if (max <= 0L || freqs.size != cores) 0 else freqs.count { it >= max * 6 / 10 }
        }
    } catch (_: Exception) { 0 }

    // ---------- Velocidad medida (aviso de móvil lento) ----------
    /** Caracteres por segundo que genera cada modelo en este móvil (media móvil, sin contar la carga). */
    fun measuredSpeed(ctx: Context, modelId: String): Float =
        ctx.getSharedPreferences("local_ai", Context.MODE_PRIVATE).getFloat("speed_$modelId", 0f)

    private fun recordSpeed(ctx: Context, modelId: String?, chars: Int, ms: Long) {
        if (modelId == null || chars < 40 || ms < 500) return
        val v = chars * 1000f / ms
        val p = ctx.getSharedPreferences("local_ai", Context.MODE_PRIVATE)
        val old = p.getFloat("speed_$modelId", 0f)
        p.edit().putFloat("speed_$modelId", if (old <= 0f) v else old * 0.6f + v * 0.4f).apply()
    }

    /** Por debajo de esto (≈ 3-4 tokens/s) un resumen con ese modelo tarda varios minutos. */
    const val SLOW_CHARS_PER_SEC = 15f

    /** ¿El modelo que se usará para Resumir/Analizar va lento en este móvil? (null = aún no medido) */
    fun qualityModelIsSlow(ctx: Context): Boolean? {
        val m = LocalModels.textModelFor(ctx, quality = true)
        val sp = measuredSpeed(ctx, m.id)
        return if (sp <= 0f) null else sp < SLOW_CHARS_PER_SEC
    }

    // ---------- Carga de motores ----------
    private fun ensureLlama(ctx: Context, quality: Boolean = false): Long {
        LocalModels.ensureChecked(ctx)
        val m = LocalModels.textModelFor(ctx, quality)
        val nThreads = threads(ctx)
        // Recargar si cambió el modelo elegido o los hilos (se fijan al crear el contexto).
        if (llama != 0L && llamaModelId == m.id && llamaThreads == nThreads) return llama
        engineProblem?.let { throw AiException(it) }
        if (!LocalModels.isReady(m)) throw AiException("El modelo de texto (${m.label}) no está descargado.")
        if (llama != 0L) { NativeLlama.nativeFree(llama); llama = 0L; llamaModelId = null }
        if (whisper != 0L) { NativeWhisper.nativeFree(whisper); whisper = 0L; whisperModelId = null }
        statusListener?.invoke("Cargando ${m.label.substringBefore(" ·")}…")
        val t0 = SystemClock.elapsedRealtime()
        val h = try {
            // Ruta de mmproj vacía = sin visión (el JNI se salta mtmd y tokeniza texto plano).
            NativeLlama.nativeLoad(LocalModels.file(ctx, m).path, "", N_CTX, nThreads)
        } catch (e: OutOfMemoryError) { 0L }
        if (h == 0L) throw AiException(NativeLlama.nativeLastError().ifBlank { "No se pudo cargar el modelo de texto." })
        Log.i(TAG, "texto: ${m.id} ($nThreads hilos) cargado en ${SystemClock.elapsedRealtime() - t0} ms; ${memLine()}")
        llama = h; llamaModelId = m.id; llamaThreads = nThreads
        return h
    }

    private fun ensureWhisper(ctx: Context): Long {
        LocalModels.ensureChecked(ctx)
        val m = LocalModels.selected(ctx, ModelKind.SPEECH)
        if (whisper != 0L && whisperModelId == m.id) return whisper
        engineProblem?.let { throw AiException(it) }
        if (!LocalModels.isReady(m)) throw AiException("El modelo de voz (${m.label}) no está descargado.")
        if (whisper != 0L) { NativeWhisper.nativeFree(whisper); whisper = 0L; whisperModelId = null }
        if (llama != 0L) { NativeLlama.nativeFree(llama); llama = 0L; llamaModelId = null }
        val t0 = SystemClock.elapsedRealtime()
        val h = try { NativeWhisper.nativeLoad(LocalModels.file(ctx, m).path) } catch (e: OutOfMemoryError) { 0L }
        if (h == 0L) throw AiException(NativeWhisper.nativeLastError().ifBlank { "No se pudo cargar el modelo de voz." })
        Log.i(TAG, "voz: ${m.id} cargado en ${SystemClock.elapsedRealtime() - t0} ms; ${memLine()}")
        whisper = h; whisperModelId = m.id
        return h
    }

    // ---------- Texto ----------
    /** Prompt con la plantilla de chat del modelo (Qwen3.5 o Gemma 4) y el modo "thinking" apagado. */
    fun chatPrompt(system: String, user: String, gemma: Boolean = false): String = if (gemma) buildString {
        // Gemma 4: <|turn>rol … <turn|>. Sin <|think|> en el sistema = sin razonamiento. El BOS lo pone el tokenizador.
        append("<|turn>system\n").append(system.trim()).append("<turn|>\n")
        append("<|turn>user\n").append(user.trim()).append("<turn|>\n")
        append("<|turn>model\n")
    } else buildString {
        append("<|im_start|>system\n").append(system.trim()).append("<|im_end|>\n")
        append("<|im_start|>user\n").append(user.trim()).append("<|im_end|>\n")
        append("<|im_start|>assistant\n<think>\n\n</think>\n\n")
    }

    private val GEMMA_THOUGHT = Regex("<\\|channel>.*?<channel\\|>", RegexOption.DOT_MATCHES_ALL)

    /** Texto entra, texto sale. */
    fun generate(
        ctx: Context, system: String, user: String,
        maxTokens: Int = 1024, s: Sampling = Sampling.NOTES,
        quality: Boolean = false,
        /** Gramática GBNF que la respuesta debe cumplir (p. ej. JSON de StructuredNotes), o null. */
        grammar: String? = null
    ): String = synchronized(lock) {
        checkCancelled()
        ProcessingService.begin(ctx)
        try { generateLocked(ctx, system, user, maxTokens, s, quality, grammar) } finally { ProcessingService.end() }
    }

    private fun generateLocked(
        ctx: Context, system: String, user: String, maxTokens: Int, s: Sampling, quality: Boolean, grammar: String?
    ): String {
        val handle = ensureLlama(ctx, quality)
        busyHandle = handle to "llama"
        try {
            val t0 = SystemClock.elapsedRealtime()
            val out = NativeLlama.nativeGenerate(
                handle, chatPrompt(system, user, llamaModelId?.startsWith("gemma") == true).toByteArray(Charsets.UTF_8), null, 0, 0, maxTokens,
                s.temp, s.topP, s.topK, s.presencePenalty, grammar?.toByteArray(Charsets.UTF_8)
            )
            val ms = SystemClock.elapsedRealtime() - t0
            Log.i(TAG, "texto [$llamaModelId${if (quality) ", calidad" else ""}]: $ms ms; ${memLine()}")
            val text = String(out, Charsets.UTF_8).replace("<think>", "").replace("</think>", "")
                // Gemma 4 puede abrir un canal de pensamiento aunque no se le pida: fuera.
                .replace(GEMMA_THOUGHT, "").replace("<turn|>", "").trim()
            recordSpeed(ctx, llamaModelId, text.length, ms)
            return text
        } catch (e: RuntimeException) {
            if (cancelRequested) throw AiException("Cancelado.")
            throw AiException(e.message ?: "El modelo se paró con un error.", e)
        } catch (e: OutOfMemoryError) {
            close(); throw AiException("No hay memoria suficiente en el móvil para esta entrada.")
        } finally { busyHandle = 0L to ""; touch() }
    }

    // ---------- Embeddings (Runa 1.0.5) ----------
    /**
     * Vectores normalizados de [texts] con EmbeddingGemma. Se carga, se usa y se libera en la misma
     * llamada: pesa poco (≈ 330 MB) y así no compite por la RAM con el modelo de texto.
     */
    fun embed(ctx: Context, texts: List<String>): List<FloatArray> = synchronized(lock) {
        LocalModels.ensureChecked(ctx)
        engineProblem?.let { throw AiException(it) }
        val m = LocalModels.EMBED_GEMMA
        if (!LocalModels.isReady(m)) throw AiException("El modelo de búsqueda no está descargado.")
        val t0 = SystemClock.elapsedRealtime()
        val h = NativeLlama.nativeLoadEmbed(LocalModels.file(ctx, m).path, threads(ctx))
        if (h == 0L) throw AiException(NativeLlama.nativeLastError().ifBlank { "No se pudo cargar el modelo de búsqueda." })
        try {
            val out = texts.map { t ->
                if (cancelRequested) throw AiException("Cancelado.")
                NativeLlama.nativeEmbed(h, t.toByteArray(Charsets.UTF_8))
            }
            Log.i(TAG, "embeddings: ${texts.size} textos en ${SystemClock.elapsedRealtime() - t0} ms")
            out
        } catch (e: RuntimeException) {
            // AiException no es RuntimeException: "Cancelado" pasa sin tocar.
            throw AiException(e.message ?: "Falló la búsqueda por significado.", e)
        } finally {
            NativeLlama.nativeFreeEmbed(h)
        }
    }

    // ---------- Voz ----------
    data class Segment(val startMs: Long, val endMs: Long, val text: String)
    data class Transcript(val language: String, val text: String, val segments: List<Segment> = emptyList())

    /** Voz a texto. [language] es un código de Whisper ("es", "en"...) o "auto". */
    fun transcribeAudio(ctx: Context, path: String, language: String = "auto"): Transcript {
        cancelRequested = false
        val pcm = try { AudioDecode.to16kMono(path) } catch (e: AiException) { throw e } catch (e: Exception) {
            throw AiException("No se pudo decodificar la grabación (${e.javaClass.simpleName}).", e)
        }
        if (pcm.isEmpty()) throw AiException("La grabación está vacía.")
        ProcessingService.begin(ctx)
        val t = try { transcribePcm(ctx, pcm, language) } finally { ProcessingService.end() }
        val text = stripNonSpeech(t.text)
        if (text.isBlank()) throw AiException(
            "No se ha detectado voz en la grabación. Habla más cerca del micrófono o graba unos segundos más."
        )
        val segs = t.segments.mapNotNull { s -> stripNonSpeech(s.text).takeIf { it.isNotBlank() }?.let { s.copy(text = it) } }
        return t.copy(text = text, segments = segs)
    }

    private fun transcribePcm(ctx: Context, pcm: FloatArray, language: String): Transcript = synchronized(lock) {
        // Runa 1.0.5: Parakeet (sherpa-onnx) en vez de Whisper si es el modelo de voz elegido.
        if (LocalModels.selected(ctx, ModelKind.SPEECH).id == LocalModels.PARAKEET.id) {
            LocalModels.ensureChecked(ctx)
            engineProblem?.let { throw AiException(it) }
            if (!LocalModels.isReady(LocalModels.PARAKEET)) throw AiException("El modelo de voz (${LocalModels.PARAKEET.label}) no está descargado.")
            // Liberar los otros motores: la RAM es para la voz.
            if (llama != 0L) { NativeLlama.nativeFree(llama); llama = 0L; llamaModelId = null }
            if (whisper != 0L) { NativeWhisper.nativeFree(whisper); whisper = 0L; whisperModelId = null }
            return try {
                Parakeet.transcribe(ctx, pcm, threads(ctx)) { cancelRequested }
            } catch (e: AiException) { throw e
            } catch (e: Throwable) {
                throw AiException("Falló el reconocimiento de voz (Parakeet): ${e.message ?: e.javaClass.simpleName}", e)
            } finally {
                // Igual que con Whisper: se libera al acabar, el siguiente paso necesita la RAM.
                Parakeet.free()
            }
        }
        val handle = ensureWhisper(ctx)
        busyHandle = handle to "whisper"
        try {
            val t0 = SystemClock.elapsedRealtime()
            val raw = String(NativeWhisper.nativeTranscribe(handle, pcm, language, LocalModels.whisperPrompt(ctx), threads(ctx)), Charsets.UTF_8)
            Log.i(TAG, "voz: ${pcm.size / AudioDecode.RATE} s de audio en ${SystemClock.elapsedRealtime() - t0} ms; ${memLine()}")
            val body = raw.substringAfter('\n', "")
            val segs = body.substringAfter('\u001E', "").split('\u001F').mapNotNull { line ->
                val f = line.split('\t', limit = 3)
                if (f.size < 3) null
                else Segment(f[0].toLongOrNull() ?: return@mapNotNull null, f[1].toLongOrNull() ?: 0L, f[2].trim())
            }
            Transcript(raw.substringBefore('\n'), body.substringBefore('\u001E').trim(), segs)
        } catch (e: RuntimeException) {
            throw AiException(e.message ?: "Falló el reconocimiento de voz.", e)
        } finally {
            busyHandle = 0L to ""
            // Liberar Whisper en cuanto acaba: el siguiente paso (ordenar/resumir) necesita la RAM.
            NativeWhisper.nativeFree(handle); whisper = 0L; whisperModelId = null
        }
    }

    /**
     * Whisper escribe etiquetas como [MÚSICA], (música), [BLANK_AUDIO] o *Aplausos* cuando no
     * oye voz. No son palabras dichas: se quitan para no crear notas con título "Música".
     */
    private val TAG_BRACKETS = Regex("""\[[^\]\n]{1,40}\]|♪+""")
    private val TAG_LINE = Regex("""^[(（*][^)）*\n]{1,40}[)）*]$""")
    internal fun stripNonSpeech(t: String): String =
        t.replace(TAG_BRACKETS, " ").lines().map { it.replace(Regex("[ \t]{2,}"), " ").trim() }
            .filter { it.isNotEmpty() && !TAG_LINE.matches(it) && it.any(Char::isLetterOrDigit) }
            .joinToString("\n").trim()

    // ---------- Control ----------
    fun cancel() {
        val (h, kind) = busyHandle
        if (h == 0L) return
        if (kind == "llama") NativeLlama.nativeCancel(h) else NativeWhisper.nativeCancel(h)
    }

    /** Libera los dos motores (también si el móvil va justo de memoria). */
    fun close() {
        cancel()
        synchronized(lock) {
            if (llama != 0L) { NativeLlama.nativeFree(llama); llama = 0L; llamaModelId = null }
            if (whisper != 0L) { NativeWhisper.nativeFree(whisper); whisper = 0L; whisperModelId = null }
        }
    }

    fun memLine(): String = try {
        val m = File("/proc/self/status").readLines().associate { it.substringBefore(':') to it.substringAfter(':').trim() }
        "RAM pico ${m["VmHWM"]}, ahora ${m["VmRSS"]}"
    } catch (_: Exception) { "RAM desconocida" }

    /**
     * Prueba real en este móvil (botón "Probar motor" en Ajustes): una tarea corta de texto con
     * el modelo elegido y la carga del modelo de voz con 1 s de silencio. Nada simulado.
     */
    fun selfTest(ctx: Context): String {
        val sb = StringBuilder()
        engineProblem?.let { return "❌ Motor no disponible: $it" }

        LocalModels.ensureChecked(ctx)
        val tm = LocalModels.selected(ctx, ModelKind.TEXT)
        if (LocalModels.isReady(tm)) {
            val t0 = SystemClock.elapsedRealtime()
            try {
                val ans = generate(ctx, "Respondes muy breve.", "Responde solo con el número: ¿cuánto es 12 más 30?", 16,
                    Sampling(0.2f, 0.8f, 20, 0f))
                val ms = SystemClock.elapsedRealtime() - t0
                val ok = ans.contains("42")
                sb.append(if (ok) "✅ " else "⚠️ ").append("Texto (${tm.label}): \"${ans.take(40)}\" en ${ms} ms\n")
            } catch (e: AiException) {
                sb.append("❌ Texto (${tm.label}): ${e.userMessage}\n")
            }
        } else sb.append("⏳ Texto: ${tm.label} no está descargado\n")

        // Runa 1.0.4: velocidad del modelo que se usa para Resumir/Analizar (aviso de móvil lento).
        val qm = LocalModels.textModelFor(ctx, quality = true)
        if (LocalModels.isReady(qm)) {
            try {
                generate(ctx, "Escribes en español.", "Escribe un párrafo de unas 40 palabras sobre un paseo por la playa.", 96,
                    Sampling(0.7f, 0.9f, 40, 0f), quality = true)
                val sp = measuredSpeed(ctx, qm.id)
                val label = qm.label.substringBefore(" ·")
                if (sp > 0f) sb.append(
                    if (sp < SLOW_CHARS_PER_SEC) "🐢 Resumir/Analizar ($label): lento en este móvil (~${sp.toInt()} letras/s). " +
                        "Un resumen puede tardar minutos: mejor desactivar \"Modelo según la tarea\" o usar un modelo más pequeño.\n"
                    else "⚡ Resumir/Analizar ($label): ~${sp.toInt()} letras/s, va bien.\n"
                )
            } catch (e: AiException) { sb.append("❌ Resumir/Analizar: ${e.userMessage}\n") }
        }
        sb.append("🧵 Hilos: ${threads(ctx)} (núcleos rápidos: ${fastCores().takeIf { it > 0 } ?: "?"} de ${Runtime.getRuntime().availableProcessors()})\n")

        val sm = LocalModels.selected(ctx, ModelKind.SPEECH)
        if (LocalModels.isReady(sm)) {
            val t0 = SystemClock.elapsedRealtime()
            try {
                transcribePcm(ctx, FloatArray(AudioDecode.RATE), "es")
                sb.append("✅ Voz (${sm.label}): cargado y probado en ${SystemClock.elapsedRealtime() - t0} ms\n")
            } catch (e: AiException) {
                sb.append("❌ Voz (${sm.label}): ${e.userMessage}\n")
            }
        } else sb.append("⏳ Voz: ${sm.label} no está descargado\n")

        if (LocalModels.isReady(LocalModels.EMBED_GEMMA)) {
            val t0 = SystemClock.elapsedRealtime()
            try {
                val v = embed(ctx, listOf("task: search result | query: comprar fruta", "title: none | text: Mañana voy a por manzanas y peras"))
                var s = 0f; for (i in v[0].indices) s += v[0][i] * v[1][i]
                sb.append("🔎 Búsqueda (${LocalModels.EMBED_GEMMA.label.substringBefore(" ·")}): ${SystemClock.elapsedRealtime() - t0} ms, parecido de prueba %.2f\n".format(s))
            } catch (e: AiException) { sb.append("❌ Búsqueda: ${e.userMessage}\n") }
        }

        sb.append(memLine())
        val report = sb.toString()
        report.lines().forEach { Log.i(TAG, "selftest: $it") }
        return report
    }
}
