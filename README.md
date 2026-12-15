<p align="center">
  <img src="docs/runa/icon.png" width="150" alt="Runa" />
</p>

<h1 align="center">ᚱ Runa</h1>

<p align="center">
  <strong>Notas de voz con IA que vive en tu móvil.</strong><br>
  Graba, transcribe, corrige, resume, analiza y pregunta a tus notas — <em>sin internet, sin cuentas, sin API keys</em>.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/IA-100%25%20en%20el%20m%C3%B3vil-2ea44f?style=for-the-badge&logo=android&logoColor=white" />
  <img src="https://img.shields.io/badge/privacidad-nada%20sale%20del%20m%C3%B3vil-0e7490?style=for-the-badge" />
  <img src="https://img.shields.io/badge/Android-8.0%2B%20%C2%B7%20arm64-3ddc84?style=for-the-badge&logo=android&logoColor=white" />
  <img src="https://img.shields.io/badge/licencia-MIT-blue?style=for-the-badge" />
</p>

<p align="center">
  <img src="https://img.shields.io/badge/versi%C3%B3n-1.0.5-orange?style=flat-square" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7f52ff?style=flat-square&logo=kotlin&logoColor=white" />
  <img src="https://img.shields.io/badge/llama.cpp-Qwen3.5%20%C2%B7%20Gemma%204-orange?style=flat-square" />
  <img src="https://img.shields.io/badge/whisper.cpp-Whisper-yellow?style=flat-square" />
  <img src="https://img.shields.io/badge/sherpa--onnx-Parakeet%20v3-76b900?style=flat-square" />
  <img src="https://img.shields.io/badge/Material%203-Expressive-6750a4?style=flat-square" />
</p>

---

## 🌳 ¿Qué es Runa?

Runa convierte lo que dices en **notas limpias en Markdown**. Toda la inteligencia artificial —el reconocimiento de voz, el modelo de lenguaje y la búsqueda— **se ejecuta en la CPU de tu móvil**. Tus grabaciones y tus notas **nunca salen del dispositivo**.

> [!NOTE]
> Runa es un fork de **[Obinot](https://github.com/LexicoON/Obinot)** (a su vez fork de **[Binot](https://github.com/DENSLnetion/Binot)**) que sustituye la IA en la nube (Gemini/Groq) por el motor local de **[Open Essential](https://github.com/X0D4N/Open-Essential)** (`llama.cpp` + `whisper.cpp`). Gracias a sus autores. ❤️

---

## ✨ Funciones

| | Función | Detalle |
|:---:|---|---|
| 🎙️ | **Grabación** | En segundo plano, con forma de onda en vivo. Al grabar **solo se transcribe**: nada se procesa sin que lo pidas |
| 🧠 | **Transcripción local** | **Parakeet v3** (muy rápido) o **Whisper** (small / large-v3 turbo), con idioma configurable |
| 📝 | **Palabras que usas** | Nombres, marcas y palabras técnicas que la transcripción escribía mal (*firmware*, *Callosa*…) |
| 🎛️ | **Modos a petición** | Dentro de cada nota: 📄 **Texto** · ✏️ **Corregido** · 📝 **Resumen** · 🔍 **Análisis**. Cada modo se genera **una vez y se guarda** (✓); ↻ **Rehacer** si no te convence |
| ✏️ | **Corregido** | Puntuación, mayúsculas, muletillas y palabras mal oídas, sin cambiar lo que dijiste |
| 📝 | **Resumen** | Lo esencial + **Lista**, **Tareas** (con día y hora) y **Citas y planes** |
| 🔍 | **Análisis** | Lo más importante · Resumen · Puntos principales · Lista · Tareas · Citas (solo las secciones con contenido) |
| 📅 | **Fechas que entienden** | "mañana", "el lunes", planes seguidos, "todo en un día", y de madrugada "mañana" es el día que empieza |
| 💬 | **Pregunta a esta nota** | Chat sobre lo que grabaste |
| 🔎 | **Pregunta a tus notas** | Chat con **todas** tus notas: busca por **significado** y por fechas, cita de qué nota sale cada dato [1] [2] |
| 🤖 | **Modelo según la tarea** | El rápido para títulos y chat de nota; **el mejor descargado** para Corregido, Resumen, Análisis y el chat general |
| 🛡️ | **Anti-invención** | Extracción estructurada con gramática, primera persona, sin duplicados ni lugares inventados, filtro anti-bucles |
| 📊 | **Progreso y cancelar** | Notificación mientras procesa, contador de tiempo y botón **Cancelar** |
| 🐢 | **Móviles modestos** | Hilos según los núcleos rápidos, aviso si va lento y opción de pasar al modelo rápido |
| 🔋 | **Ahorro de RAM** | Cada motor se libera al terminar; los modelos se descargan solos tras 90 s sin uso |
| 🏷️ | **Organización** | Etiquetas de colores, búsqueda de texto completo, papelera, copias de seguridad |
| 📦 | **Formato `.runa`** | Comparte una nota con su audio, su fecha y sus modos guardados (importa también `.binot`) |
| ☁️ | **Nube opcional** | Gemini/Groq siguen disponibles solo si los configuras tú (*IA en la nube (opcional)*) |

---

## 🧠 Modelos

Se descargan **una vez** desde *Ajustes → IA local* (o en la bienvenida). Cada fichero se verifica por **tamaño y SHA-256**.

### 📝 Texto (`llama.cpp`, GGUF Q4_K_M)

| Modelo | Tamaño | Para quién |
|---|:---:|---|
| Qwen3.5 0.8B | 533 MB | Móviles con poca RAM |
| **Qwen3.5 2B** ⭐ | 1,3 GB | Equilibrio calidad/velocidad |
| Gemma 4 E2B | 3,1 GB | Muy bueno en español; 6 GB de RAM o más |
| Qwen3.5 4B | 2,7 GB | Mejores resúmenes; 8 GB de RAM o más |
| **Gemma 4 E4B** 🏆 | 5,0 GB | Máxima calidad; móviles potentes (12 GB de RAM o más) |

### 🎙️ Voz

| Modelo | Motor | Tamaño | Para quién |
|---|---|:---:|---|
| **Whisper small** ⭐ | whisper.cpp | 190 MB | Ligero y multilingüe |
| Whisper large-v3 turbo | whisper.cpp | 574 MB | Más preciso con ruido o acentos |
| **Parakeet v3** ⚡ | sherpa-onnx | 670 MB | Mucho más rápido; ideal para móviles modestos (no usa *Palabras que usas*) |

### 🔎 Búsqueda (opcional)

| Modelo | Tamaño | Qué hace |
|---|:---:|---|
| EmbeddingGemma 300M (Q8) | 333 MB | Que *Pregunta a tus notas* encuentre notas aunque uses otras palabras |

> [!TIP]
> **Móvil modesto:** Parakeet v3 + Qwen3.5 2B (o Gemma 4 E2B).
> **Móvil potente:** Parakeet v3 o Whisper turbo + Gemma 4 E4B + EmbeddingGemma.

> [!IMPORTANT]
> Requiere un procesador **ARM de 64 bits con `dotprod` y `fp16`** (prácticamente cualquier móvil de gama media/alta desde 2019).

---

## 🔒 Privacidad

| | |
|---|---|
| 🎙️ Audio | Se procesa en el móvil y se guarda en el almacenamiento privado de la app |
| 🧠 IA | `llama.cpp`, `whisper.cpp` y `sherpa-onnx` en la CPU. **Sin servidores** |
| 🚫 Reconocedor del teléfono | **No se usa** (Runa ya no tiene *Modo rápido* ni *texto en vivo*) |
| 🌐 Internet | Solo para **descargar modelos** (Hugging Face) y **buscar actualizaciones** (GitHub). Nunca para tus notas |
| ☁️ Nube | Desactivada por defecto. Solo si tú configuras una API key y apagas *Usar IA local* |

---

## 📥 Instalación

1. Descarga el APK de **[Releases](https://github.com/BlackArchmm/Runa/releases/latest)**.
2. Instálalo y sigue la bienvenida: en **"IA en tu móvil"** pulsa *Descargar modelos recomendados*.
3. ¡Graba tu primera nota! (funciona en modo avión ✈️)

Las actualizaciones se avisan dentro de la app: *Ajustes → Actualizaciones*. Se instalan **encima** sin perder notas.

---

## 🛠️ Compilar desde el código

| Herramienta | Versión |
|---|---|
| JDK | 17 o 21 |
| Android SDK | platform `android-37.0`, build-tools `36.0.0` |
| NDK | `28.2.13676358` |
| CMake | `3.22.1` |
| Gradle | 9.7.1 (wrapper incluido) |

```bash
git clone https://github.com/BlackArchmm/Runa.git && cd Runa
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
bash tools/fetch-engines.sh          # llama.cpp + whisper.cpp fijados y verificados por SHA-256
./gradlew assembleDebug
```

> [!NOTE]
> `sherpa-onnx` (Parakeet) va como AAR oficial en `app/libs/sherpa-onnx-1.13.5.aar` (incluido en el repo).

> [!WARNING]
> El **release** se firma con `keystore.properties` (no incluido en el repo). Sin él, usa `assembleDebug`.

---

## 🏗️ Arquitectura

| Capa | Ficheros |
|---|---|
| 🧩 Motores nativos (JNI) | `app/src/main/cpp/llama_jni.cpp` (texto + embeddings), `whisper/src/main/cpp/whisper_jni.cpp` |
| 🎙️ Voz | `ai/LocalAi.kt` (Whisper), `ai/Parakeet.kt` (sherpa-onnx) |
| 🧠 Texto | `ai/LocalNotes.kt` (prompts, troceado, anti-bucle), `ai/StructuredNotes.kt` (Resumen/Análisis con gramática JSON) |
| 🔎 Chat y búsqueda | `ai/NotesAssistant.kt` (Pregunta a tus notas), `ai/NoteEmbeddings.kt` (búsqueda por significado) |
| 💾 Modos guardados | `data/AiCache.kt` (Corregido/Resumen/Análisis por nota) |
| 📦 Modelos | `ai/LocalModels.kt` (catálogo, descargas, SHA-256), `ai/ModelDownloadService.kt` |
| ⚙️ UI | `ui/screens/ResultScreen.kt` (modos), `ui/screens/LocalAiSettings.kt` (Ajustes → IA local) |

El registro detallado de cómo se construyó, paso a paso, está en **[`LOCAL.md`](LOCAL.md)**.

---

## 📜 Licencias y créditos

| Proyecto | Licencia | Fichero |
|---|---|---|
| **Runa** | MIT | [`LICENSE`](LICENSE) |
| [Obinot](https://github.com/LexicoON/Obinot) / [Binot](https://github.com/DENSLnetion/Binot) | MIT | [`LICENSE-OBINOT`](LICENSE-OBINOT) · [`README-OBINOT.md`](README-OBINOT.md) |
| [Open Essential](https://github.com/X0D4N/Open-Essential) | MIT | [`LICENSE-OPEN-ESSENTIAL`](LICENSE-OPEN-ESSENTIAL) |
| llama.cpp · whisper.cpp | MIT | [`NOTICES-OPEN-ESSENTIAL`](NOTICES-OPEN-ESSENTIAL) |
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (k2-fsa) | Apache-2.0 | `app/libs/` |
| Qwen3.5 (Alibaba Cloud) | Apache-2.0 | Se descarga aparte |
| Gemma 4 · EmbeddingGemma (Google) | Ver su ficha en Hugging Face | Se descargan aparte |
| Whisper (OpenAI) | MIT | Se descarga aparte |
| Parakeet TDT 0.6B v3 (NVIDIA) | CC-BY-4.0 | Se descarga aparte |

---

## ✅ Checklist rápida

- [ ] Instalar el APK desde **Releases**
- [ ] Bienvenida → **Descargar modelos recomendados**
- [ ] *Ajustes → IA local* → elegir **modelo de voz** (Parakeet v3 si tu móvil es modesto)
- [ ] (Opcional) descargar un modelo de texto mejor: **Gemma 4 E2B / E4B** o **Qwen3.5 4B**
- [ ] (Opcional) descargar **EmbeddingGemma** para la búsqueda por significado
- [ ] *Ajustes → IA local* → **Idioma en el que hablas** y **Palabras que usas**
- [ ] **Probar motor**
- [ ] Grabar una nota en ✈️ modo avión, abrirla y tocar **📝 Resumen**
