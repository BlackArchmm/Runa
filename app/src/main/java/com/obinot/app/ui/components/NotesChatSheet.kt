package com.obinot.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.obinot.app.ai.AiException
import com.obinot.app.ai.LocalModels
import com.obinot.app.ai.NotesAssistant
import com.obinot.app.data.NoteEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Un mensaje del chat general (en memoria: se borra al cerrar). */
private data class NotesChatMsg(val fromUser: Boolean, val text: String, val sources: List<NoteEntity> = emptyList())

/**
 * Runa 1.0.4 — "Pregunta a tus notas": chat sobre TODAS las notas, desde el Historial.
 * Las respuestas citan las notas ([1], [2]…) y debajo salen como botones para abrirlas.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NotesChatSheet(
    loadNotes: suspend () -> List<NoteEntity>,
    onOpenNote: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val messages = remember { mutableStateListOf<NotesChatMsg>() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Buscando en tus notas…") }
    val listState = rememberLazyListState()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val dateFmt = remember { SimpleDateFormat("d MMM", Locale("es", "ES")) }

    LaunchedEffect(messages.size, busy) {
        val n = messages.size + (if (busy) 1 else 0)
        if (n > 0) listState.animateScrollToItem(n - 1)
    }

    fun send(q: String) {
        val question = q.trim()
        if (question.isEmpty() || busy) return
        input = ""
        val history = messages.zipWithNext().filter { (a, b) -> a.fromUser && !b.fromUser }
            .map { (a, b) -> NotesAssistant.Turn(a.text, b.text) }
        messages += NotesChatMsg(true, question)
        busy = true
        status = "Buscando en tus notas…"
        com.obinot.app.ai.LocalAi.statusListener = { msg -> scope.launch { status = msg } }
        scope.launch {
            val reply = withContext(Dispatchers.IO) {
                try {
                    if (!LocalModels.useLocal(context)) {
                        NotesChatMsg(false, "El chat con tus notas funciona con la IA local. Actívala en Ajustes → IA local.")
                    } else {
                        val lang = com.obinot.app.data.SettingsRepository.resolveAiLanguage(
                            com.obinot.app.data.SettingsRepository(context).aiLanguageFlow.first()
                        )
                        val a = NotesAssistant.answer(context, question, loadNotes(), history, lang)
                        NotesChatMsg(false, a.text, a.sources)
                    }
                } catch (e: AiException) {
                    NotesChatMsg(false, if (e.userMessage.startsWith("Cancelado")) "Cancelado." else "No he podido responder: ${e.userMessage}")
                } catch (e: Exception) {
                    NotesChatMsg(false, "No he podido responder (${e.javaClass.simpleName}).")
                }
            }
            com.obinot.app.ai.LocalAi.statusListener = null
            messages += reply
            busy = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = 16.dp)
                .imePadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Pregunta a tus notas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text(
                "Responde solo con lo que pone en tus notas y te dice de cuál lo ha sacado.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        Column {
                            Text("Prueba con:", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "¿Qué tengo pendiente?",
                                    "¿Qué grabé ayer?",
                                    "Resúmeme esta semana",
                                    "Escribe un mensaje con lo que tengo que comprar"
                                ).forEach { s -> SuggestionChip(onClick = { send(s) }, label = { Text(s) }) }
                            }
                        }
                    }
                }
                itemsIndexed(messages) { _, m ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start) {
                        Column(
                            Modifier
                                .widthIn(max = 340.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (m.fromUser) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            if (m.fromUser) {
                                Text(m.text, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            } else {
                                MarkdownText(
                                    text = m.text,
                                    scrollState = rememberScrollState(),
                                    highlightsInfo = null,
                                    onSavedHighlightClick = { _, _, _, _, _ -> },
                                    onResolveSelection = { null },
                                    highlightQuery = "",
                                    onCheckboxToggle = {},
                                    onMathCopy = {},
                                    fontFamily = FontFamily.SansSerif,
                                    linePositions = null,
                                    enableScroll = false,
                                    compact = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.weight(1f))
                                    IconButton(onClick = {
                                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(
                                            m.text.replace(Regex("\\s?\\[\\d{1,2}]"), "")
                                        ))
                                        android.widget.Toast.makeText(context, "Copiado", android.widget.Toast.LENGTH_SHORT).show()
                                    }) { Icon(Icons.Default.ContentCopy, "Copiar", Modifier.size(18.dp)) }
                                }
                                if (m.sources.isNotEmpty()) {
                                    Text("De tus notas:", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        m.sources.forEach { n ->
                                            AssistChip(
                                                onClick = { onOpenNote(n.id) },
                                                leadingIcon = { Icon(Icons.Outlined.Description, null, Modifier.size(16.dp)) },
                                                label = {
                                                    // La fecha va delante: si el título es largo, se corta el título, no la fecha.
                                                    Text(
                                                        "${dateFmt.format(Date(n.timestamp))} · ${n.title.ifBlank { "Nota" }}",
                                                        maxLines = 1,
                                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (busy) item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = {
                            com.obinot.app.ai.LocalAi.requestCancel()
                        }) { Text("Cancelar") }
                    }
                }
            }

            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (input.isEmpty()) Text(
                        "Pregunta algo sobre tus notas…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        enabled = !busy,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { send(input) }, enabled = !busy && input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Enviar", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
