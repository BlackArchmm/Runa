package com.obinot.app.ai

import android.util.Log

/**
 * Paso 2 de Obinot Local: comprobar que las dos librerías nativas (liboe_llama.so y
 * liboe_whisper.so) se cargan en este móvil y responden por JNI. No carga ningún modelo
 * (todavía no hay modelos), solo pide la versión/info a cada motor.
 *
 * Ver en el PC:  adb logcat -s OL-engine
 */
object EngineCheck {
    private const val TAG = "OL-engine"

    fun run(): String {
        val sb = StringBuilder()
        CpuCheck.problem?.let { sb.append("CPU: ").append(it).append('\n') }

        val llama = NativeLlama.unavailable?.let { "NO ($it)" } ?: try {
            "OK -> ${NativeLlama.nativeVersion()}"
        } catch (t: Throwable) { "ERROR JNI (${t.javaClass.simpleName}: ${t.message})" }

        val whisper = NativeWhisper.unavailable?.let { "NO ($it)" } ?: try {
            "OK -> ${NativeWhisper.nativeSystemInfo()}"
        } catch (t: Throwable) { "ERROR JNI (${t.javaClass.simpleName}: ${t.message})" }

        sb.append("llama.cpp: ").append(llama).append('\n')
        sb.append("whisper.cpp: ").append(whisper)
        val report = sb.toString()
        report.lines().forEach { Log.i(TAG, it) }
        return report
    }
}
