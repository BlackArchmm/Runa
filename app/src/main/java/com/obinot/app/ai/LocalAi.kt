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
     * Hilos de CPU: todos menos 2 (para la UI y el sistema), entre 2 y 6. En un móvil de
     * 8 núcleos son 6, que aprovecha los núcleos grandes sin ahogar al resto.
     */
    fun threads(ctx: Context): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        val chosen = LocalModels.threadsSetting(ctx)
        return if (chosen > 0) chosen.coerceIn(1, cores) else (cores - 2).coerceIn(2, 6)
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
    /** Prompt con la plantilla de chat de Qwen3.5 y el modo "thinking" apagado. */
    fun chatPrompt(system: String, user: String): String = buildString {
        append("<|im_start|>system\n").append(system.trim()).append("<|im_end|>\n")
        append("<|im_start|>user\n").append(user.trim()).append("<|im_end|>\n")
        append("<|im_start|>assistant\n<think>\n\n</think>\n\n")
    }

    /** Texto entra, texto sale. */
    fun generate(
        ctx: Context, system: String, user: String,
        maxTokens: Int = 1024, s: Sampling = Sampling.NOTES,
        quality: Boolean = false,
        /** Gramática GBNF que la respuesta debe cumplir (p. ej. JSON de StructuredNotes), o null. */
        grammar: String? = null
    ): String = synchronized(lock) {
        checkCancelled()
        val handle = ensureLlama(ctx, quality)
        busyHandle = handle to "llama"
        try {
            val t0 = SystemClock.elapsedRealtime()
            val out = NativeLlama.nativeGenerate(
                handle, chatPrompt(system, user).toByteArray(Charsets.UTF_8), null, 0, 0, maxTokens,
                s.temp, s.topP, s.topK, s.presencePenalty, grammar?.toByteArray(Charsets.UTF_8)
            )
            Log.i(TAG, "texto [$llamaModelId${if (quality) ", calidad" else ""}]: ${SystemClock.elapsedRealtime() - t0} ms; ${memLine()}")
            String(out, Charsets.UTF_8).replace("<think>", "").replace("</think>", "").trim()
        } catch (e: RuntimeException) {
            if (cancelRequested) throw AiException("Cancelado.")
            throw AiException(e.message ?: "El modelo se paró con un error.", e)
        } catch (e: OutOfMemoryError) {
            close(); throw AiException("No hay memoria suficiente en el móvil para esta entrada.")
        } finally { busyHandle = 0L to ""; touch() }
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
        val t = transcribePcm(ctx, pcm, language)
        val text = stripNonSpeech(t.text)
        if (text.isBlank()) throw AiException(
            "No se ha detectado voz en la grabación. Habla más cerca del micrófono o graba unos segundos más."
        )
        val segs = t.segments.mapNotNull { s -> stripNonSpeech(s.text).takeIf { it.isNotBlank() }?.let { s.copy(text = it) } }
        return t.copy(text = text, segments = segs)
    }

    private fun transcribePcm(ctx: Context, pcm: FloatArray, language: String): Transcript = synchronized(lock) {
        val handle = ensureWhisper(ctx)
        busyHandle = handle to "whisper"
        try {
            val t0 = SystemClock.elapsedRealtime()
            val raw = String(NativeWhisper.nativeTranscribe(handle, pcm, language, threads(ctx)), Charsets.UTF_8)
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

        sb.append(memLine())
        val report = sb.toString()
        report.lines().forEach { Log.i(TAG, "selftest: $it") }
        return report
    }
}
