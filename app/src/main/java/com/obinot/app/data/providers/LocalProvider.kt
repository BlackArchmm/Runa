package com.obinot.app.data.providers

import android.content.Context
import com.obinot.app.ai.LocalAi
import com.obinot.app.ai.Sampling
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Provider local de Runa: texto con Qwen3.5 (llama.cpp) y voz con Whisper (whisper.cpp),
 * todo en el móvil. Encaja en el ProviderRouter de Obinot como uno más.
 *
 * No necesita API key de verdad: los ViewModels le pasan la "key" ficticia [LOCAL_KEY] solo
 * cuando el modo efectivo es local, así el router nunca lo usa en los modos de nube.
 * Sus errores (AiException) no son reintentables: el router no hace failover a la nube,
 * para que nada salga del móvil sin que el usuario lo haya elegido.
 */
class LocalProvider(private val appContext: Context) : AiProvider() {

    override val id: String = PROVIDER_ID
    override val displayName: String = "En el móvil"
    override val requiresApiKey: Boolean = false
    override val supportsKeyRotation: Boolean = false

    override val models: List<ProviderModel> = listOf(
        ProviderModel(
            id = "local-text",
            displayName = "Qwen3.5 (local)",
            capabilities = setOf(
                ProviderCapability.FAST,
                ProviderCapability.QUALITY,
                ProviderCapability.LONG_CONTEXT,
                ProviderCapability.CHAT,
                ProviderCapability.TITLE
            )
        ),
        ProviderModel(
            id = "local-speech",
            displayName = "Whisper (local)",
            capabilities = setOf(ProviderCapability.TRANSCRIPTION)
        )
    )

    override suspend fun generateText(
        apiKey: String,
        model: ProviderModel,
        systemPrompt: String,
        userPrompt: String,
        maxOutputTokens: Int?
    ): String? = withContext(Dispatchers.IO) {
        LocalAi.generate(
            appContext, systemPrompt, userPrompt,
            maxTokens = maxOutputTokens ?: DEFAULT_MAX_TOKENS,
            s = Sampling.NOTES
        ).ifBlank { null }
    }

    override suspend fun transcribe(
        apiKey: String,
        model: ProviderModel,
        audioFile: File
    ): String? = withContext(Dispatchers.IO) {
        val t = LocalAi.transcribeAudio(
            appContext, audioFile.absolutePath, com.obinot.app.ai.LocalModels.speechLanguage(appContext)
        )
        com.obinot.app.ai.AudioSegments.save(audioFile.absolutePath, t.segments)
        t.text.ifBlank { null }
    }

    companion object {
        const val PROVIDER_ID = "local"
        const val LOCAL_KEY = "on-device"

        /** Tope de salida; el JNI lo recorta a lo que quepa en la ventana de 8192 tokens. */
        const val DEFAULT_MAX_TOKENS = 4096
    }
}
