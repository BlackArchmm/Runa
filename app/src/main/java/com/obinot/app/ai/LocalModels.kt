package com.obinot.app.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Qué hace un modelo: texto (llama.cpp) o voz (whisper.cpp). */
enum class ModelKind { TEXT, SPEECH, EMBED }

/** Un fichero de modelo: nombre oficial, de dónde sale, tamaño exacto y SHA-256. */
data class ModelFile(
    val id: String,
    val kind: ModelKind,
    val label: String,
    val description: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    /** Runa 1.0.5: calidad relativa (para elegir "el mejor descargado"); no se puede usar el tamaño: Gemma 4 pesa más por sus embeddings. */
    val rank: Int = 0,
)

sealed class ModelState {
    data object Missing : ModelState()
    data class Downloading(val done: Long, val total: Long) : ModelState()
    data object Verifying : ModelState()
    data object Ready : ModelState()
    data class Failed(val message: String) : ModelState()
}

/**
 * Catálogo y descargas de los modelos locales de Obinot Local.
 *
 * Basado en Models.kt de Open Essential (MIT): la descarga se reanuda desde su ".part"
 * (también si se cerró la app), se comprueba tamaño exacto + SHA-256 y solo entonces se
 * renombra a su nombre oficial. Los ficheros viven en el almacenamiento privado de la app.
 *
 * Diferencias con Open Essential:
 *   - Sin proyector de visión (Obinot no analiza imágenes): ~205 MB menos.
 *   - Varios modelos por tipo, y el usuario elige cuál usar.
 */
object LocalModels {

    private const val HF = "https://huggingface.co"

    // ---------- Texto (Qwen3.5, Apache-2.0, GGUF Q4_K_M de Unsloth) ----------
    val QWEN_0_8B = ModelFile(
        "qwen3.5-0.8b", ModelKind.TEXT, "Qwen3.5 0.8B · Ligero",
        "Rápido y pequeño. Para móviles con poca RAM; calidad justa en español.",
        "Qwen3.5-0.8B-Q4_K_M.gguf",
        "$HF/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf",
        532_517_120L, "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517", rank = 1
    )
    val QWEN_2B = ModelFile(
        "qwen3.5-2b", ModelKind.TEXT, "Qwen3.5 2B · Recomendado",
        "Equilibrio entre calidad y velocidad para ordenar y resumir notas.",
        "Qwen3.5-2B-Q4_K_M.gguf",
        "$HF/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_K_M.gguf",
        1_280_835_840L, "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223", rank = 2
    )
    val QWEN_4B = ModelFile(
        "qwen3.5-4b", ModelKind.TEXT, "Qwen3.5 4B · Calidad",
        "Mejores resúmenes y análisis. Más lento; pide 8 GB de RAM o más.",
        "Qwen3.5-4B-Q4_K_M.gguf",
        "$HF/unsloth/Qwen3.5-4B-GGUF/resolve/main/Qwen3.5-4B-Q4_K_M.gguf",
        2_740_937_888L, "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4", rank = 4
    )

    // ---------- Texto (Gemma 4 de Google, Apache-2.0, GGUF Q4_K_M de Unsloth) — Runa 1.0.5 ----------
    // Plantilla de chat propia (<|turn>…<turn|>): ver LocalAi.chatPrompt.
    val GEMMA4_E2B = ModelFile(
        "gemma4-e2b", ModelKind.TEXT, "Gemma 4 E2B · Equilibrado",
        "De Google. Muy bueno en español para su tamaño. Pide 6 GB de RAM o más.",
        "gemma-4-E2B-it-Q4_K_M.gguf",
        "$HF/unsloth/gemma-4-E2B-it-GGUF/resolve/main/gemma-4-E2B-it-Q4_K_M.gguf",
        3_106_738_272L, "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8", rank = 3
    )
    val GEMMA4_E4B = ModelFile(
        "gemma4-e4b", ModelKind.TEXT, "Gemma 4 E4B · Máxima calidad",
        "De Google. El mejor para resumir y analizar. Para móviles potentes: 12 GB de RAM o más.",
        "gemma-4-E4B-it-Q4_K_M.gguf",
        "$HF/unsloth/gemma-4-E4B-it-GGUF/resolve/main/gemma-4-E4B-it-Q4_K_M.gguf",
        4_977_171_584L, "85a896a047553e842f25297ee5b031d64ff30147d9c4af17b1e4b394cd1fab87", rank = 5
    )

    // ---------- Voz (Whisper de OpenAI, MIT, formato ggml de whisper.cpp) ----------
    val WHISPER_SMALL = ModelFile(
        "whisper-small", ModelKind.SPEECH, "Whisper small · Recomendado",
        "Multilingüe y ligero. Buena transcripción en español.",
        "ggml-small-q5_1.bin",
        "$HF/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
        190_085_487L, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"
    )
    val WHISPER_TURBO = ModelFile(
        "whisper-large-v3-turbo", ModelKind.SPEECH, "Whisper large-v3 turbo · Calidad",
        "Bastante más preciso, sobre todo con ruido o acentos. Más lento.",
        "ggml-large-v3-turbo-q5_0.bin",
        "$HF/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
        574_041_195L, "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"
    )

    // ---------- Voz (NVIDIA Parakeet TDT 0.6B v3, CC-BY-4.0, int8 de sherpa-onnx) — Runa 1.0.5 ----------
    // Son 4 ficheros: el encoder es el "modelo" que se ve en la lista; decoder, joiner y tokens van
    // como partes ocultas que se descargan, comprueban y borran con él.
    private const val PK = "$HF/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main"
    val PARAKEET = ModelFile(
        "parakeet-v3", ModelKind.SPEECH, "Parakeet v3 · Rápido",
        "De NVIDIA. Mucho más rápido que Whisper y casi igual de preciso; ideal para móviles modestos. No usa \"Palabras que usas\".",
        "parakeet-v3-encoder.int8.onnx", "$PK/encoder.int8.onnx",
        653_312_901L, "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8"
    )
    val PARAKEET_PARTS = listOf(
        ModelFile("parakeet-v3-decoder", ModelKind.SPEECH, "Parakeet v3 (decoder)", "", "parakeet-v3-decoder.int8.onnx",
            "$PK/decoder.int8.onnx", 11_845_274L, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
        ModelFile("parakeet-v3-joiner", ModelKind.SPEECH, "Parakeet v3 (joiner)", "", "parakeet-v3-joiner.int8.onnx",
            "$PK/joiner.int8.onnx", 6_355_277L, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
        ModelFile("parakeet-v3-tokens", ModelKind.SPEECH, "Parakeet v3 (tokens)", "", "parakeet-v3-tokens.txt",
            "$PK/tokens.txt", 93_939L, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
    )
    /** Partes ocultas de cada modelo de varios ficheros. */
    private fun partsOf(m: ModelFile) = if (m.id == PARAKEET.id) PARAKEET_PARTS else emptyList()
    private val HIDDEN get() = PARAKEET_PARTS

    // ---------- Búsqueda por significado (EmbeddingGemma 300M de Google, GGUF Q8 de ggml-org) — Runa 1.0.5 ----------
    val EMBED_GEMMA = ModelFile(
        "embeddinggemma-300m", ModelKind.EMBED, "EmbeddingGemma · Búsqueda por significado",
        "Hace que \"Pregunta a tus notas\" encuentre notas por lo que dicen, aunque uses otras palabras. Ligero.",
        "embeddinggemma-300M-Q8_0.gguf",
        "$HF/ggml-org/embeddinggemma-300M-GGUF/resolve/main/embeddinggemma-300M-Q8_0.gguf",
        333_590_944L, "b5ce9d77a3fc4b3b39ccb5643c36777911cc4eb46a66962eadfa3f5f60490d63"
    )

    val ALL = listOf(QWEN_0_8B, QWEN_2B, QWEN_4B, GEMMA4_E2B, GEMMA4_E4B, WHISPER_SMALL, WHISPER_TURBO, PARAKEET, EMBED_GEMMA)
    fun byKind(kind: ModelKind) = ALL.filter { it.kind == kind }
    private fun default(kind: ModelKind) = when (kind) {
        ModelKind.TEXT -> QWEN_2B
        ModelKind.SPEECH -> WHISPER_SMALL
        ModelKind.EMBED -> EMBED_GEMMA
    }

    /** Scope propio: las descargas siguen aunque se salga de Ajustes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Estado observable desde Compose, por id de modelo. */
    val state = mutableStateMapOf<String, ModelState>()
    private val jobs = ConcurrentHashMap<String, Job>()

    // ---------- Preferencias ----------
    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("local_ai", Context.MODE_PRIVATE)

    fun selected(ctx: Context, kind: ModelKind): ModelFile {
        val id = prefs(ctx).getString("sel_" + kind.name, null)
        return ALL.firstOrNull { it.id == id && it.kind == kind } ?: default(kind)
    }

    fun select(ctx: Context, m: ModelFile) {
        prefs(ctx).edit().putString("sel_" + m.kind.name, m.id).apply()
    }

    /** Usar la IA local para las notas (paso 4). Por defecto sí: Runa es local primero. */
    fun useLocal(ctx: Context): Boolean = prefs(ctx).getBoolean("use_local", true)
    fun setUseLocal(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("use_local", v).apply() }

    /**
     * Idioma en el que HABLAS (para Whisper). Fijarlo es más preciso y rápido que "auto",
     * que adivina con los primeros 30 s y a veces se equivoca en notas cortas.
     */
    val SPEECH_LANGUAGES = listOf(
        "auto" to "Automático", "es" to "Español", "en" to "English", "ca" to "Català",
        "pt" to "Português", "fr" to "Français", "it" to "Italiano", "de" to "Deutsch"
    )

    fun speechLanguage(ctx: Context): String {
        val saved = prefs(ctx).getString("speech_lang", null)
        if (saved != null) return saved
        val dev = java.util.Locale.getDefault().language.lowercase()
        return if (SPEECH_LANGUAGES.any { it.first == dev }) dev else "auto"
    }

    fun setSpeechLanguage(ctx: Context, code: String) { prefs(ctx).edit().putString("speech_lang", code).apply() }

    /**
     * Modelo según la tarea: títulos, chat y notas cortas usan el modelo marcado (rápido);
     * Ordenar, Resumir y Analizar usan el modelo de texto MÁS GRANDE que esté descargado
     * (el 2B entraba en bucles de repetición reescribiendo textos largos).
     */
    fun autoByTask(ctx: Context) = prefs(ctx).getBoolean("auto_by_task", true)
    fun setAutoByTask(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("auto_by_task", v).apply() }

    /** Modelo de texto a usar. [quality] = tarea exigente (resumir/analizar). */
    fun textModelFor(ctx: Context, quality: Boolean): ModelFile {
        val sel = selected(ctx, ModelKind.TEXT)
        if (!quality || !autoByTask(ctx)) return sel
        val best = byKind(ModelKind.TEXT).filter { isReady(it) }.maxByOrNull { it.rank } ?: return sel
        return if (best.rank > sel.rank) best else sel
    }

    /** Notas cortas: con Resumir/Analizar, solo ordenar por debajo de N palabras (evita inventar). */
    val SHORT_NOTE_OPTIONS = listOf(30, 60, 100)
    fun shortNotesTidyOnly(ctx: Context) = prefs(ctx).getBoolean("short_tidy_only", false)
    fun setShortNotesTidyOnly(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("short_tidy_only", v).apply() }
    fun shortNoteWords(ctx: Context) = prefs(ctx).getInt("short_words", 60)
    fun setShortNoteWords(ctx: Context, v: Int) { prefs(ctx).edit().putInt("short_words", v).apply() }
    /** Runa 1.0.5: palabras que el usuario usa y Whisper oye mal (firmware, nombres, marcas). */
    fun vocabulary(ctx: Context): String = prefs(ctx).getString("vocabulary", "")!!.trim()
    fun setVocabulary(ctx: Context, v: String) { prefs(ctx).edit().putString("vocabulary", v).apply() }
    private fun vocabList(ctx: Context) =
        vocabulary(ctx).split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    /** Pista para Whisper: la lista como texto previo (corta: si es larga, Whisper puede repetirla). */
    fun whisperPrompt(ctx: Context): String = vocabList(ctx).joinToString(", ").take(200).let { if (it.isEmpty()) "" else "$it." }
    /** Línea para el modelo de texto al corregir. */
    fun vocabularyHint(ctx: Context): String = vocabList(ctx).joinToString(", ").let {
        if (it.isEmpty()) "" else "Words this person often says (if the transcript has a misheard version of one, write the correct one): $it."
    }

    fun shortNoteNotice(ctx: Context) = prefs(ctx).getBoolean("short_notice", true)
    fun setShortNoteNotice(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("short_notice", v).apply() }

    /** Hilos de CPU para los motores: 0 = automático (núcleos − 2, entre 2 y 6). */
    val THREAD_OPTIONS = listOf(0, 2, 4, 6, 8)
    fun threadsSetting(ctx: Context): Int = prefs(ctx).getInt("threads", 0)
    fun setThreadsSetting(ctx: Context, v: Int) { prefs(ctx).edit().putInt("threads", v).apply() }

    fun wifiOnly(ctx: Context): Boolean = prefs(ctx).getBoolean("wifi_only", true)
    fun setWifiOnly(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("wifi_only", v).apply() }

    private fun verifiedStamp(ctx: Context, m: ModelFile) = prefs(ctx).getLong("ok_" + m.id, -1L)
    private fun setVerified(ctx: Context, m: ModelFile, stamp: Long) {
        prefs(ctx).edit().putLong("ok_" + m.id, stamp).apply()
    }

    // ---------- Ficheros ----------
    fun dir(ctx: Context) = File(ctx.filesDir, "models").apply { mkdirs() }
    fun file(ctx: Context, m: ModelFile) = File(dir(ctx), m.fileName)
    private fun part(ctx: Context, m: ModelFile) = File(dir(ctx), m.fileName + ".part")

    fun diskUsed(ctx: Context): Long = dir(ctx).listFiles()?.sumOf { it.length() } ?: 0L

    fun isReady(m: ModelFile) = state[m.id] == ModelState.Ready && partsOf(m).all { state[it.id] == ModelState.Ready }

    /**
     * Garantiza que el estado de los modelos se ha leído del disco al menos una vez en este
     * proceso. Sin esto, tras reinstalar/reiniciar la app el mapa estaba vacío hasta abrir
     * Ajustes → IA local, y los modelos parecían "no descargados". Llamar en hilo de fondo.
     */
    @Synchronized
    fun ensureChecked(ctx: Context) {
        if ((ALL + HIDDEN).any { state[it.id] == null }) refreshNow(ctx)
    }

    /** Comprueba qué hay en el móvil (tamaño, y SHA-256 una vez por cambio del fichero). */
    fun refresh(ctx: Context) {
        scope.launch { refreshNow(ctx) }
    }

    @Synchronized
    fun refreshNow(ctx: Context) {
        for (m in ALL + HIDDEN) {
            if (jobs[m.id]?.isActive == true) continue
            val f = file(ctx, m)
            state[m.id] = when {
                !f.exists() -> ModelState.Missing
                f.length() != m.bytes -> ModelState.Failed("Tamaño incorrecto. Bórralo y descárgalo otra vez.")
                verifiedStamp(ctx, m) == f.lastModified() -> ModelState.Ready
                else -> {
                    state[m.id] = ModelState.Verifying
                    if (sha256(f) == m.sha256) { setVerified(ctx, m, f.lastModified()); ModelState.Ready }
                    else ModelState.Failed("El fichero está dañado. Bórralo y descárgalo otra vez.")
                }
            }
        }
    }

    // ---------- Descarga ----------
    fun download(ctx: Context, m: ModelFile) {
        val app = ctx.applicationContext
        if (jobs[m.id]?.isActive == true || isReady(m)) return
        val mainReady = state[m.id] == ModelState.Ready
        state[m.id] = ModelState.Downloading(part(app, m).length(), m.bytes)
        jobs[m.id] = scope.launch {
            state[m.id] = try {
                // Primero las partes pequeñas (si faltan); si alguna falla, se informa en el modelo.
                var partFail: ModelState? = null
                for (p in partsOf(m)) {
                    if (state[p.id] == ModelState.Ready) continue
                    state[m.id] = ModelState.Downloading(0, m.bytes)
                    val r = fetch(app, p); state[p.id] = r
                    if (r != ModelState.Ready) { partFail = r; break }
                }
                partFail ?: if (mainReady) ModelState.Ready else fetch(app, m)
            } catch (e: CancellationException) {
                ModelState.Failed("Cancelado. Pulsa Descargar para continuar.")
            } catch (e: Exception) {
                ModelState.Failed("Falló la descarga (${e.javaClass.simpleName}). Revisa la conexión y reintenta.")
            }
        }
        ModelDownloadService.start(app)
    }

    fun cancel(m: ModelFile) { jobs[m.id]?.cancel() }
    fun cancelAll() { ALL.forEach { cancel(it) } }
    fun anyDownloading(): Boolean = ALL.any { jobs[it.id]?.isActive == true }

    /** Bytes descargados y esperados de las descargas en curso. */
    fun progress(): Pair<Long, Long> {
        var done = 0L; var total = 0L
        for (m in ALL) {
            if (jobs[m.id]?.isActive != true) continue
            total += m.bytes
            done += when (val s = state[m.id]) {
                is ModelState.Downloading -> s.done
                ModelState.Verifying -> m.bytes
                else -> 0L
            }
        }
        return done to total
    }

    fun delete(ctx: Context, m: ModelFile) {
        partsOf(m).forEach { p ->
            file(ctx, p).delete(); part(ctx, p).delete()
            prefs(ctx).edit().remove("ok_" + p.id).apply()
            state[p.id] = ModelState.Missing
        }
        cancel(m)
        file(ctx, m).delete(); part(ctx, m).delete()
        prefs(ctx).edit().remove("ok_" + m.id).apply()
        state[m.id] = ModelState.Missing
    }

    private suspend fun fetch(ctx: Context, m: ModelFile): ModelState {
        if (wifiOnly(ctx) && !onUnmeteredNetwork(ctx)) {
            return ModelState.Failed("Esperando WiFi. Desactiva \"Solo WiFi\" para usar datos móviles.")
        }
        val part = part(ctx, m)
        if (part.length() > m.bytes) part.delete()
        val need = m.bytes - part.length()
        if (dir(ctx).usableSpace < need + 50_000_000L) return ModelState.Failed("No hay espacio suficiente en el móvil.")
        if (need > 0) {
            val c = URL(m.url).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            if (part.length() > 0) c.setRequestProperty("Range", "bytes=${part.length()}-")
            val code = c.responseCode
            val append = code == 206
            if (code != 200 && code != 206) { c.disconnect(); return ModelState.Failed("El servidor respondió $code. Reintenta más tarde.") }
            if (!append) part.delete()
            try {
                c.inputStream.use { input ->
                    FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = part.length()
                        var last = 0L
                        while (true) {
                            if (!currentCoroutineContext().isActive) throw CancellationException()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done - last > 512 * 1024) { state[m.id] = ModelState.Downloading(done, m.bytes); last = done }
                        }
                    }
                }
            } finally { c.disconnect() }
        }
        state[m.id] = ModelState.Verifying
        if (part.length() != m.bytes) return ModelState.Failed("Descarga incompleta. Pulsa Descargar para continuar.")
        if (sha256(part) != m.sha256) { part.delete(); return ModelState.Failed("La descarga llegó dañada y se borró. Reintenta.") }
        val f = file(ctx, m)
        f.delete()
        if (!part.renameTo(f)) return ModelState.Failed("No se pudo guardar el fichero.")
        setVerified(ctx, m, f.lastModified())
        return ModelState.Ready
    }

    // ---------- Importar a mano (selector de archivos del sistema) ----------
    /**
     * Copia un fichero elegido por el usuario al almacenamiento privado, y solo lo guarda si es
     * uno de [ALL] por tamaño exacto y SHA-256. Devuelve un mensaje para la UI (en el hilo principal).
     */
    fun import(ctx: Context, uri: Uri, onDone: (String) -> Unit) {
        val app = ctx.applicationContext
        scope.launch {
            val msg = try {
                val cr = app.contentResolver
                var name: String? = null; var size = -1L
                cr.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0) name = c.getString(ni)
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                    }
                }
                val m = (ALL + HIDDEN).firstOrNull { it.fileName == name } ?: (ALL + HIDDEN).firstOrNull { it.bytes == size }
                when {
                    m == null -> "\"${name ?: "Ese archivo"}\" no es ninguno de los modelos de la lista."
                    size >= 0 && size != m.bytes -> "${m.fileName} tiene un tamaño incorrecto ($size bytes, se esperaban ${m.bytes})."
                    dir(app).usableSpace < m.bytes + 50_000_000L -> "No hay espacio suficiente para ${m.fileName}."
                    else -> {
                        cancel(m)
                        state[m.id] = ModelState.Verifying
                        val tmp = File(dir(app), m.fileName + ".import")
                        cr.openInputStream(uri)!!.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o, 1 shl 20) } }
                        when {
                            tmp.length() != m.bytes -> {
                                tmp.delete(); state[m.id] = ModelState.Failed("El archivo importado tenía un tamaño incorrecto.")
                                "${m.fileName}: tamaño incorrecto, no se guardó."
                            }
                            sha256(tmp) != m.sha256 -> {
                                tmp.delete(); state[m.id] = ModelState.Failed("El archivo importado no coincide con su SHA-256.")
                                "${m.fileName}: dañado o es otro archivo, no se guardó."
                            }
                            else -> {
                                val f = file(app, m); f.delete(); part(app, m).delete()
                                if (!tmp.renameTo(f)) { tmp.delete(); state[m.id] = ModelState.Missing; "${m.fileName} no se pudo guardar." }
                                else { setVerified(app, m, f.lastModified()); state[m.id] = ModelState.Ready; "${m.fileName} importado y verificado ✅" }
                            }
                        }
                    }
                }
            } catch (e: Exception) { "Falló la importación: ${e.message ?: e.javaClass.simpleName}" }
            withContext(Dispatchers.Main) { onDone(msg) }
        }
    }

    private fun onUnmeteredNetwork(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ?: false
    } catch (_: SecurityException) {
        true // Sin permiso para mirar la red: no bloqueamos la descarga por ello.
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(f, "r").use { r ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = r.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
