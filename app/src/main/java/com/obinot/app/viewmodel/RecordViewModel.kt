package com.obinot.app.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.obinot.app.data.NoteEntity
import com.obinot.app.data.NoteRepository
import com.obinot.app.data.SettingsRepository
import com.obinot.app.data.providers.ProviderCapability
import com.obinot.app.data.providers.ProviderRouter
import com.obinot.app.utils.AudioRecorderManager
import com.obinot.app.utils.RecordingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecordViewModel(
    private val audioRecorderManager: AudioRecorderManager,
    private val repository: NoteRepository,
    private val geminiApiKey: String,
    private val groqApiKey: String,
    private val appContext: Context,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    /**
     * Router de providers. Se instancia una vez por ViewModel; los providers
     * en sí son stateless, así que no hay costo real más allá de la lista.
     */
    private val router: ProviderRouter = ProviderRouter.default()

    val isRecording: StateFlow<Boolean> = audioRecorderManager.isRecording
    val amplitude: StateFlow<Float> = audioRecorderManager.amplitude
    val recognizedText: StateFlow<String> = audioRecorderManager.recognizedText

    /**
     * Estado del toggle "Live Transcript" (Settings → Recording Mode → Accurate).
     * RecordScreen lo usa para decidir qué cartel mostrar durante la grabación:
     * - ON:  "Listening..." (hay recognizer corriendo)
     * - OFF: "Recording... (will transcribe with AI)" (solo se graba audio)
     */
    val liveTranscriptEnabled: StateFlow<Boolean> = settingsRepository.liveTranscriptFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    private val _recordingSeconds = MutableStateFlow(0)
    val recordingSeconds: StateFlow<Int> = _recordingSeconds.asStateFlow()
    private var timerJob: Job? = null

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private var pendingAudioPath: String? = null

    /**
     * Notas recientes para el carrusel de RecordScreen.
     *
     * Antes: polling cada 1.5s con getAllNotesSync(). Eso corría un full table
     * scan continuo en gama baja y mantenía la DB caliente aunque la pantalla
     * no estuviera visible.
     *
     * Ahora: Flow reactivo directo de Room. Cuando la tabla cambia (insert/update/
     * delete), Room re-emite y `stateIn` propaga. Cuando no hay subscribers activos
     * por más de 5s, el upstream se cancela solo — cero CPU en background.
     */
    val recentNotes: StateFlow<List<NoteEntity>> = repository.getRecentNotes(16)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    /**
     * Runa: modo real de la grabación en curso. Si se pidió Fast (0) pero el móvil no tiene
     * reconocedor de voz del sistema (ROMs sin servicios de Google), Obinot simulaba texto
     * falso. Aquí se graba como Accurate (1): audio + Whisper local al abrir la nota.
     */
    private var sessionMode: Int? = null

    private fun resolveMode(isEmulator: Boolean, recordMode: Int): Int =
        if (recordMode == 0 && !isEmulator &&
            !android.speech.SpeechRecognizer.isRecognitionAvailable(appContext)
        ) 1 else recordMode

    fun toggleRecording(isEmulator: Boolean, recordMode: Int) {
        if (isRecording.value) {
            pendingAudioPath = audioRecorderManager.stopRecording()
            stopTimer()
            _isPaused.value = false
            RecordingService.stop(appContext)
        } else {
            // Runa: en llamada o videollamada (WhatsApp, Meet…) Android da el micro a esa app y
            // aquí se grabaría silencio. Avisamos en vez de grabar una nota vacía.
            if (isCallActive()) {
                android.widget.Toast.makeText(
                    appContext, appContext.getString(com.obinot.app.R.string.record_call_active),
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return
            }
            _isPaused.value = false
            pendingAudioPath = null
            // Leer el flag de live transcript para pasárselo al manager.
            // Fast (mode 0) siempre corre el recognizer; Accurate (mode 1) lo hace
            // solo si el usuario lo pidió.
            val liveTranscript = liveTranscriptEnabled.value
            val mode = resolveMode(isEmulator, recordMode)
            sessionMode = mode
            audioRecorderManager.startRecording(
                isEmulator = isEmulator,
                mode = mode,
                liveTranscriptEnabled = liveTranscript
            )
            startTimer()
            maybeStartBackgroundService()
        }
    }

    private fun isCallActive(): Boolean = try {
        val am = appContext.getSystemService(android.media.AudioManager::class.java)
        am?.mode == android.media.AudioManager.MODE_IN_CALL ||
            am?.mode == android.media.AudioManager.MODE_IN_COMMUNICATION
    } catch (_: Exception) { false }

    fun stopRecordingInstant() {
        pendingAudioPath = audioRecorderManager.stopRecording()
        stopTimer()
        _isPaused.value = false
        _recordingSeconds.value = 0
        RecordingService.stop(appContext)
    }

    private fun maybeStartBackgroundService() {
        viewModelScope.launch {
            if (settingsRepository.backgroundRecordingFlow.first()) {
                RecordingService.start(appContext)
            }
        }
    }

    fun pauseRecording() {
        if (!isRecording.value || _isPaused.value) return
        _isPaused.value = true
        stopTimer()
        audioRecorderManager.pauseRecording()
    }

    fun resumeRecording() {
        if (!isRecording.value || !_isPaused.value) return
        _isPaused.value = false
        resumeTimer()
        audioRecorderManager.resumeRecording()
    }

    fun stopFromPaused(isEmulator: Boolean) {
        if (!_isPaused.value) return
        pendingAudioPath = audioRecorderManager.stopRecording()
        _isPaused.value = false
        _recordingSeconds.value = 0
        RecordingService.stop(appContext)
    }

    private fun startTimer() {
        _recordingSeconds.value = 0
        timerJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                _recordingSeconds.value += 1
            }
        }
    }

    private fun resumeTimer() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                _recordingSeconds.value += 1
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    suspend fun saveNote(requestedMode: Int, provider: Int = 0): Boolean {
        delay(300)
        // Runa: usar el modo con el que de verdad se grabó (ver resolveMode).
        val recordMode = sessionMode ?: requestedMode
        sessionMode = null

        val path = pendingAudioPath

        // Modo Accurate (1): se guarda el audio y, si el live transcript estaba
        // activado y el recognizer capturó algo, se adjunta como transcripción
        // preliminar con un marcador. Si no hay texto, se guarda como
        // "Pending Transcription" y el ResultViewModel dispara la transcripción
        // con IA automáticamente al abrir la nota.
        //
        // Modo Fast (0): se guarda solo el texto del recognizer. Si está vacío,
        // no se guarda la nota.
        val text = if (recordMode == 1) {
            val phoneText = recognizedText.value.trim()
            if (phoneText.isNotEmpty()) {
                "${AudioRecorderManager.PHONE_TRANSCRIPTION_MARKER}\n$phoneText"
            } else {
                AudioRecorderManager.PENDING_TRANSCRIPTION
            }
        } else {
            recognizedText.value.trim()
        }

        if (recordMode == 0 && text.isEmpty()) {
            return false
        }

        val note = NoteEntity(
            title = "",
            rawText = text,
            summary = null,
            isPinned = false,
            audioPath = path
        )

        val id = withContext(Dispatchers.IO) { repository.insert(note).toInt() }

        // El título se genera con IA solo si es modo Fast (en Accurate el
        // texto aún no existe hasta que se transcriba). El router se encarga
        // de elegir el provider según el modo configurado.
        if (recordMode == 0) {
            generateTitleForNote(id, text, provider)
        }

        pendingAudioPath = null
        return true
    }

    /**
     * Genera un título corto (3-5 palabras) usando el router.
     *
     * En modo Dynamic los títulos van primero a Groq (Gemini se reserva
     * para audio grande y texto largo). En modos explícitos (0 o 1) solo
     * hay un provider con key configurada.
     *
     * Si el router no encuentra candidatos (ninguna key configurada), no
     * hace nada y la nota se queda con título vacío — la UI ya maneja ese
     * caso mostrando "Empty Note" o similar.
     */
    private fun generateTitleForNote(noteId: Int, text: String, cloudProvider: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Runa: si la IA local está activada, el título también se hace en el móvil.
                val provider = com.obinot.app.ai.LocalAi.effectiveProvider(appContext, cloudProvider)
                val apiKeys = buildApiKeysMap(provider)
                if (apiKeys.isEmpty()) return@launch

                val systemPrompt = "You are a title generator. Output ONLY a 3-5 word title in the same language as the input. No quotes, no explanation."
                val userPrompt = "Text:\n${text.take(500)}"

                val aiTitle = if (provider == com.obinot.app.ai.LocalAi.PROVIDER_LOCAL)
                    com.obinot.app.ai.LocalNotes.title(appContext, text, language =
                        SettingsRepository.resolveAiLanguage(settingsRepository.aiLanguageFlow.first()))
                else router.generateTextWithFallback(
                    capability = ProviderCapability.TITLE,
                    apiKeys = apiKeys,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    // Dynamic: los títulos van a Groq para no gastar cuota de Gemini.
                    preferredProviderId = if (provider == 2 && apiKeys.containsKey("groq")) "groq" else null
                )

                if (!aiTitle.isNullOrBlank()) {
                    val savedNote = repository.getNoteById(noteId)
                    if (savedNote != null) {
                        repository.update(savedNote.copy(title = aiTitle))
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Map de API keys según el modo (0 = Gemini, 1 = Groq, 2 = Dynamic).
     * Lee las listas completas desde settings para que la rotación de keys
     * funcione también al generar títulos.
     */
    private suspend fun buildApiKeysMap(provider: Int): Map<String, List<String>> {
        val map = mutableMapOf<String, List<String>>()
        if (provider == com.obinot.app.ai.LocalAi.PROVIDER_LOCAL) {
            map[com.obinot.app.data.providers.LocalProvider.PROVIDER_ID] =
                listOf(com.obinot.app.data.providers.LocalProvider.LOCAL_KEY)
            return map
        }
        val gemini = settingsRepository.geminiApiKeysFlow.first().filter { it.isNotBlank() }
            .ifEmpty { listOf(geminiApiKey).filter { it.isNotBlank() } }
        val groq = settingsRepository.groqApiKeysFlow.first().filter { it.isNotBlank() }
            .ifEmpty { listOf(groqApiKey).filter { it.isNotBlank() } }
        when (provider) {
            0 -> if (gemini.isNotEmpty()) map["gemini"] = gemini
            1 -> if (groq.isNotEmpty()) map["groq"] = groq
            else -> {
                if (gemini.isNotEmpty()) map["gemini"] = gemini
                if (groq.isNotEmpty()) map["groq"] = groq
            }
        }
        return map
    }

    override fun onCleared() {
        super.onCleared()
        audioRecorderManager.stopRecording()
        stopTimer()
        _isPaused.value = false
        RecordingService.stop(appContext)
    }

    companion object {
        fun provideFactory(
            audioRecorderManager: AudioRecorderManager,
            repository: NoteRepository,
            geminiApiKey: String,
            groqApiKey: String,
            appContext: Context,
            settingsRepository: SettingsRepository
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return RecordViewModel(audioRecorderManager, repository, geminiApiKey, groqApiKey, appContext, settingsRepository) as T
                }
            }
    }
}