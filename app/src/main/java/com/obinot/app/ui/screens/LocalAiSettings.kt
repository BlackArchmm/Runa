package com.obinot.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.obinot.app.ai.LocalAi
import com.obinot.app.ai.LocalModels
import com.obinot.app.ai.ModelFile
import com.obinot.app.ai.ModelKind
import com.obinot.app.ai.ModelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Contenido de la sección "IA local" en Ajustes (Obinot Local, paso 3):
 * elegir, descargar, importar y borrar modelos, y probar el motor en este móvil.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LocalAiSettingsContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { LocalModels.refresh(context) }

    var selText by remember { mutableStateOf(LocalModels.selected(context, ModelKind.TEXT).id) }
    var selSpeech by remember { mutableStateOf(LocalModels.selected(context, ModelKind.SPEECH).id) }
    var wifiOnly by remember { mutableStateOf(LocalModels.wifiOnly(context)) }
    var useLocal by remember { mutableStateOf(LocalModels.useLocal(context)) }
    // Apagar la IA local: aviso si no hay API keys y opción de liberar el espacio de los modelos.
    var offDialog by remember { mutableStateOf(false) }
    var offHasKeys by remember { mutableStateOf(true) }
    var offBytes by remember { mutableStateOf(0L) }
    var speechLang by remember { mutableStateOf(LocalModels.speechLanguage(context)) }
    var threadsSel by remember { mutableStateOf(LocalModels.threadsSetting(context)) }
    var autoTask by remember { mutableStateOf(LocalModels.autoByTask(context)) }
    var shortOnly by remember { mutableStateOf(LocalModels.shortNotesTidyOnly(context)) }
    var shortWords by remember { mutableStateOf(LocalModels.shortNoteWords(context)) }
    var shortNotice by remember { mutableStateOf(LocalModels.shortNoteNotice(context)) }
    var importMsg by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importMsg = "Importando y verificando…"
            LocalModels.import(context, uri) { importMsg = it }
        }
    }

    fun startDownload(m: ModelFile) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        LocalModels.download(context, m)
    }

    Column {
        // ---------- Estado del motor ----------
        val problem = LocalAi.engineProblem
        Text(
            text = if (problem == null) "✅ Motor local listo (llama.cpp + whisper.cpp)" else "❌ $problem",
            style = MaterialTheme.typography.bodyMedium,
            color = if (problem == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Todo se procesa en el móvil. Internet solo se usa para descargar los modelos.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // ---------- Usar para las notas (paso 4) ----------
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Usar IA local para las notas", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    if (useLocal) "Transcribir, ordenar, resumir, títulos y chat se hacen en el móvil. Nada sale a la nube."
                    else "Desactivado: se usa Gemini/Groq con tus API keys (sección de abajo).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = useLocal, onCheckedChange = { on ->
                if (on) { useLocal = true; LocalModels.setUseLocal(context, true) }
                else scope.launch {
                    val repo = com.obinot.app.data.SettingsRepository(context)
                    offHasKeys = repo.geminiApiKeysFlow.first().any { it.isNotBlank() } ||
                        repo.groqApiKeysFlow.first().any { it.isNotBlank() }
                    offBytes = LocalModels.ALL.map { LocalModels.file(context, it) }.filter { it.exists() }.sumOf { it.length() }
                    offDialog = true
                }
            })
        }
        if (offDialog) {
            val gb = "%.1f".format(offBytes / 1e9)
            fun turnOff(deleteModels: Boolean) {
                if (deleteModels) LocalModels.ALL.forEach { LocalModels.delete(context, it) }
                LocalAi.close()
                useLocal = false; LocalModels.setUseLocal(context, false); offDialog = false
            }
            AlertDialog(
                onDismissRequest = { offDialog = false },
                title = { Text("Apagar la IA local") },
                text = {
                    Column {
                        if (!offHasKeys) Text(
                            "⚠️ No has puesto ninguna API key. Sin una, las notas no se podrán procesar. " +
                                "Añádela en \"IA en la nube (opcional)\" o deja encendida la IA local.",
                            color = MaterialTheme.colorScheme.error
                        )
                        if (offBytes > 0) {
                            if (!offHasKeys) Spacer(Modifier.height(8.dp))
                            Text("Los modelos descargados ocupan $gb GB. Puedes borrarlos para liberar espacio; si vuelves a la IA local, se descargan otra vez.")
                        }
                        if (offHasKeys && offBytes == 0L) Text("Las notas se procesarán con Gemini/Groq usando tus API keys.")
                    }
                },
                confirmButton = { TextButton(onClick = { turnOff(false) }) { Text("Apagar") } },
                dismissButton = {
                    Row {
                        if (offBytes > 0) TextButton(onClick = { turnOff(true) }) { Text("Apagar y borrar modelos") }
                        TextButton(onClick = { offDialog = false }) { Text("Cancelar") }
                    }
                }
            )
        }

        // ---------- Texto ----------
        Spacer(Modifier.height(16.dp))
        Text("Modelo de texto", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        LocalModels.byKind(ModelKind.TEXT).forEach { m ->
            ModelRow(
                m = m,
                selected = m.id == selText,
                onSelect = { LocalModels.select(context, m); selText = m.id },
                onDownload = { startDownload(m) },
                onCancel = { LocalModels.cancel(m) },
                onDelete = { LocalModels.delete(context, m) }
            )
            Spacer(Modifier.height(8.dp))
        }

        // ---------- Modelo según la tarea ----------
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Elegir modelo según la tarea", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Títulos, chat y notas cortas usan el modelo marcado (rápido). Ordenar, Resumir y Analizar usan el más grande que tengas descargado (más fiel).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = autoTask, onCheckedChange = { autoTask = it; LocalModels.setAutoByTask(context, it) })
        }

        // ---------- Voz ----------
        Spacer(Modifier.height(8.dp))
        Text("Modelo de voz", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        LocalModels.byKind(ModelKind.SPEECH).forEach { m ->
            ModelRow(
                m = m,
                selected = m.id == selSpeech,
                onSelect = { LocalModels.select(context, m); selSpeech = m.id },
                onDownload = { startDownload(m) },
                onCancel = { LocalModels.cancel(m) },
                onDelete = { LocalModels.delete(context, m) }
            )
            Spacer(Modifier.height(8.dp))
        }

        // ---------- Búsqueda por significado (Runa 1.0.5) ----------
        Spacer(Modifier.height(4.dp))
        Text("Búsqueda por significado", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Opcional. Con este modelo, \"Pregunta a tus notas\" encuentra notas por lo que dicen aunque uses otras palabras. Sin él, busca por palabras y fechas.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        LocalModels.byKind(ModelKind.EMBED).forEach { m ->
            ModelRow(
                m = m,
                selected = LocalModels.isReady(m),
                onSelect = { },
                onDownload = { startDownload(m) },
                onCancel = { LocalModels.cancel(m) },
                onDelete = { LocalModels.delete(context, m); com.obinot.app.ai.NoteEmbeddings.clear(context) }
            )
            Spacer(Modifier.height(8.dp))
        }

        // ---------- Idioma de la voz (Whisper) ----------
        Spacer(Modifier.height(4.dp))
        Text("Idioma en el que hablas", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Fijarlo hace la transcripción más precisa y rápida que \"Automático\".",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LocalModels.SPEECH_LANGUAGES.forEach { (code, name) ->
                FilterChip(
                    selected = speechLang == code,
                    onClick = { speechLang = code; LocalModels.setSpeechLanguage(context, code) },
                    label = { Text(name) }
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        // ---------- Palabras que uso (Runa 1.0.5) ----------
        Text("Palabras que usas", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Separadas por comas: nombres, marcas o palabras técnicas que la transcripción escribe mal (firmware, Callosa…). Se usan al transcribir y en ✏️ Corregido.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        var vocab by remember { mutableStateOf(LocalModels.vocabulary(context)) }
        OutlinedTextField(
            value = vocab,
            onValueChange = { vocab = it; LocalModels.setVocabulary(context, it) },
            placeholder = { Text("Ej.: firmware, Runa, OnePlus") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))

        // ---------- Notas cortas ----------
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Notas cortas: solo ordenar", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    if (shortOnly) "Con Resumir o Analizar, las notas de menos de $shortWords palabras solo se ordenan."
                    else "Apagado: las notas cortas también se resumen o analizan, en versión breve (1-2 frases) para no inventar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = shortOnly, onCheckedChange = { shortOnly = it; LocalModels.setShortNotesTidyOnly(context, it) })
        }
        run {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LocalModels.SHORT_NOTE_OPTIONS.forEach { n ->
                    FilterChip(
                        selected = shortWords == n,
                        onClick = { shortWords = n; LocalModels.setShortNoteWords(context, n) },
                        label = { Text("< $n palabras") }
                    )
                }
            }
            if (shortOnly) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(
                    "Mostrar aviso \"Nota corta\" en la nota",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = shortNotice, onCheckedChange = { shortNotice = it; LocalModels.setShortNoteNotice(context, it) })
            }
        }
        Spacer(Modifier.height(12.dp))

        // ---------- Hilos de CPU ----------
        Text("Hilos de CPU", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Más hilos suele ir más rápido pero calienta y gasta más. Auto = ${LocalAi.autoThreads()} en este móvil (${Runtime.getRuntime().availableProcessors()} núcleos, ${LocalAi.fastCores().takeIf { it > 0 } ?: "?"} grandes).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LocalModels.THREAD_OPTIONS.forEach { n ->
                FilterChip(
                    selected = threadsSel == n,
                    onClick = { threadsSel = n; LocalModels.setThreadsSetting(context, n) },
                    label = { Text(if (n == 0) "Auto" else "$n") }
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        // ---------- Opciones ----------
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Solo con WiFi", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Los modelos pesan cientos de MB o varios GB.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it; LocalModels.setWifiOnly(context, it) })
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                Text("Importar archivo")
            }
            FilledTonalButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    testResult = null
                    scope.launch {
                        testResult = withContext(Dispatchers.IO) {
                            try { LocalAi.selfTest(context) } catch (t: Throwable) { "❌ ${t.javaClass.simpleName}: ${t.message}" }
                        }
                        testing = false
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                if (testing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("Probar motor")
            }
        }

        importMsg?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        testResult?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(8.dp))
        val usedMb = LocalModels.diskUsed(context) / 1_000_000
        // Leer el estado hace que se recalcule al terminar descargas/borrados.
        LocalModels.state.size
        Text(
            "Espacio usado por modelos: $usedMb MB",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelRow(
    m: ModelFile,
    selected: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val st = LocalModels.state[m.id] ?: ModelState.Missing
    Card(
        onClick = onSelect,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(Modifier.weight(1f)) {
                Text(m.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${m.description} · ${sizeLabel(m.bytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                when (st) {
                    ModelState.Missing -> Text("No descargado", style = MaterialTheme.typography.labelSmall)
                    ModelState.Ready -> Text("✅ Listo", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    ModelState.Verifying -> Text("Verificando SHA-256…", style = MaterialTheme.typography.labelSmall)
                    is ModelState.Failed -> Text(st.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    is ModelState.Downloading -> {
                        val f = if (st.total > 0) (st.done.toFloat() / st.total).coerceIn(0f, 1f) else 0f
                        Text("Descargando ${st.done / 1_000_000} / ${st.total / 1_000_000} MB", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            when (st) {
                ModelState.Missing, is ModelState.Failed -> TextButton(onClick = onDownload) { Text("Descargar") }
                is ModelState.Downloading -> TextButton(onClick = onCancel) { Text("Cancelar") }
                ModelState.Verifying -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                ModelState.Ready -> TextButton(onClick = onDelete) { Text("Borrar") }
            }
        }
    }
}

private fun sizeLabel(bytes: Long): String =
    if (bytes >= 1_000_000_000L) "%.1f GB".format(bytes / 1_000_000_000.0) else "${bytes / 1_000_000} MB"

/**
 * Runa: página del onboarding que sustituye a "elige proveedor + API key".
 * Ofrece descargar los dos modelos recomendados (Qwen3.5 2B + Whisper small, ~1,5 GB).
 * Se puede saltar: la descarga también está en Ajustes → IA local.
 */
@Composable
fun OnboardingLocalModelsPage() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { LocalModels.refresh(context) }
    val recommended = listOf(LocalModels.QWEN_2B, LocalModels.WHISPER_SMALL)
    var wifiOnly by remember { mutableStateOf(LocalModels.wifiOnly(context)) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun download(m: ModelFile) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        LocalModels.download(context, m)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("IA en tu móvil", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Runa transcribe, ordena y resume tus notas en el propio móvil: sin internet, sin cuentas y sin API keys. " +
                "Solo hay que descargar los modelos una vez (unos 1,5 GB).",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        LocalAi.engineProblem?.let {
            Text("❌ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
        }

        recommended.forEach { m ->
            ModelRow(
                m = m,
                selected = true,
                onSelect = {},
                onDownload = { download(m) },
                onCancel = { LocalModels.cancel(m) },
                onDelete = { LocalModels.delete(context, m) }
            )
            Spacer(Modifier.height(8.dp))
        }

        val allReady = recommended.all { LocalModels.state[it.id] == ModelState.Ready }
        val anyBusy = recommended.any { LocalModels.state[it.id] is ModelState.Downloading || LocalModels.state[it.id] == ModelState.Verifying }
        FilledTonalButton(
            enabled = !allReady && !anyBusy,
            onClick = {
                recommended.forEach { LocalModels.select(context, it) }
                recommended.filter { LocalModels.state[it.id] != ModelState.Ready }.forEach { download(it) }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                when {
                    allReady -> "✅ Modelos listos"
                    anyBusy -> "Descargando… puedes seguir"
                    else -> "Descargar modelos recomendados"
                }
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Solo con WiFi", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it; LocalModels.setWifiOnly(context, it) })
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "La descarga sigue en segundo plano aunque continúes. También puedes hacerlo más tarde en Ajustes → IA local " +
                "(ahí está el modelo de 4B, más fiel para resumir).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
