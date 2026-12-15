package com.obinot.app.ai

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig

/**
 * Runa 1.0.5: voz rápida y local con NVIDIA Parakeet TDT 0.6B v3 (int8) vía sherpa-onnx (k2-fsa),
 * la misma librería que Yoice. Mucho más rápido que Whisper en móviles modestos; pone puntuación
 * y mayúsculas y detecta el idioma solo (25 idiomas europeos). No admite "Palabras que usas".
 *
 * El audio se trocea en ventanas de ~25 s cortadas en un silencio: así la RAM no crece con
 * grabaciones largas y cada trozo da sus frases con tiempos (para "tocar una frase y oírla").
 */
internal object Parakeet {
    private const val TAG = "OL-parakeet"
    private const val RATE = 16_000
    private const val WINDOW_S = 25
    private const val SEARCH_S = 4 // busca el silencio en los últimos segundos de cada ventana

    private var rec: OfflineRecognizer? = null
    private var recThreads = 0

    fun loaded() = rec != null

    fun free() {
        rec?.release(); rec = null
    }

    private fun ensure(ctx: Context, threads: Int): OfflineRecognizer {
        rec?.let { if (recThreads == threads) return it; free() }
        val m = LocalModels.PARAKEET
        fun path(f: ModelFile) = LocalModels.file(ctx, f).path
        val parts = LocalModels.PARAKEET_PARTS
        val cfg = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = path(m),
                    decoder = path(parts[0]),
                    joiner = path(parts[1]),
                ),
                tokens = path(parts[2]),
                numThreads = threads,
                debug = false,
                provider = "cpu",
                modelType = "nemo_transducer",
            ),
            decodingMethod = "greedy_search",
        )
        val t0 = SystemClock.elapsedRealtime()
        val r = OfflineRecognizer(null, cfg) // como Yoice: sin AssetManager = modelos desde ficheros
        Log.i(TAG, "cargado en ${SystemClock.elapsedRealtime() - t0} ms ($threads hilos)")
        rec = r; recThreads = threads
        return r
    }

    fun transcribe(ctx: Context, pcm: FloatArray, threads: Int, isCancelled: () -> Boolean): LocalAi.Transcript {
        val r = ensure(ctx, threads)
        val t0 = SystemClock.elapsedRealtime()
        val texts = StringBuilder()
        val segs = mutableListOf<LocalAi.Segment>()
        var start = 0
        while (start < pcm.size) {
            if (isCancelled()) throw AiException("Cancelado.")
            val end = cutPoint(pcm, start)
            val chunk = pcm.copyOfRange(start, end)
            val stream = r.createStream()
            try {
                stream.acceptWaveform(chunk, RATE)
                r.decode(stream)
                val res = r.getResult(stream)
                val text = res.text.trim()
                if (text.isNotEmpty()) {
                    if (texts.isNotEmpty()) texts.append(' ')
                    texts.append(text)
                    segs += sentences(res.tokens, res.timestamps, text, start * 1000L / RATE, end * 1000L / RATE)
                }
            } finally { stream.release() }
            start = end
        }
        Log.i(TAG, "voz: ${pcm.size / RATE} s de audio en ${SystemClock.elapsedRealtime() - t0} ms")
        return LocalAi.Transcript("auto", texts.toString(), segs)
    }

    /** Fin de la ventana: el tramo de 0,1 s más silencioso de sus últimos segundos. */
    private fun cutPoint(pcm: FloatArray, start: Int): Int {
        val hard = start + WINDOW_S * RATE
        if (hard >= pcm.size) return pcm.size
        val step = RATE / 10
        var best = hard; var bestE = Float.MAX_VALUE
        var i = hard - SEARCH_S * RATE
        while (i + step <= hard) {
            var e = 0f
            for (k in i until i + step) e += pcm[k] * pcm[k]
            if (e < bestE) { bestE = e; best = i + step / 2 }
            i += step
        }
        return best
    }

    /**
     * Frases con tiempos a partir de los tokens: se corta tras . ? ! …
     * Si la librería no da tiempos, todo el trozo es una frase.
     */
    private fun sentences(
        tokens: Array<String>, times: FloatArray, text: String, offMs: Long, endMs: Long
    ): List<LocalAi.Segment> {
        if (tokens.isEmpty() || times.size != tokens.size) return listOf(LocalAi.Segment(offMs, endMs, text))
        val out = mutableListOf<LocalAi.Segment>()
        val cur = StringBuilder()
        var segStart = -1L
        for (i in tokens.indices) {
            val t = offMs + (times[i] * 1000).toLong()
            if (segStart < 0) segStart = t
            cur.append(tokens[i])
            val tok = tokens[i].trim()
            if (tok.endsWith(".") || tok.endsWith("?") || tok.endsWith("!") || tok.endsWith("…")) {
                val next = if (i + 1 < tokens.size) offMs + (times[i + 1] * 1000).toLong() else endMs
                out += LocalAi.Segment(segStart, next, cur.toString().replace('▁', ' ').trim())
                cur.clear(); segStart = -1L
            }
        }
        if (cur.isNotBlank()) out += LocalAi.Segment(segStart.coerceAtLeast(offMs), endMs, cur.toString().replace('▁', ' ').trim())
        return out.filter { it.text.isNotEmpty() }
    }
}
