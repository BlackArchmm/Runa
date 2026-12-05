<p align="center">
  <img src="docs/runa/icon.png" width="150" alt="Runa" />
</p>

<h1 align="center">ᚱ Runa</h1>

<p align="center">
  <strong>Notas de voz con IA que vive en tu móvil.</strong><br>
  Graba, transcribe, ordena, resume y analiza — <em>sin internet, sin cuentas, sin API keys</em>.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/IA-100%25%20en%20el%20m%C3%B3vil-2ea44f?style=for-the-badge&logo=android&logoColor=white" />
  <img src="https://img.shields.io/badge/privacidad-nada%20sale%20del%20m%C3%B3vil-0e7490?style=for-the-badge" />
  <img src="https://img.shields.io/badge/Android-8.0%2B%20%C2%B7%20arm64-3ddc84?style=for-the-badge&logo=android&logoColor=white" />
  <img src="https://img.shields.io/badge/licencia-MIT-blue?style=for-the-badge" />
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7f52ff?style=flat-square&logo=kotlin&logoColor=white" />
  <img src="https://img.shields.io/badge/llama.cpp-Qwen3.5-orange?style=flat-square" />
  <img src="https://img.shields.io/badge/whisper.cpp-Whisper-yellow?style=flat-square" />
  <img src="https://img.shields.io/badge/Material%203-Expressive-6750a4?style=flat-square" />
</p>

---

## 🌳 ¿Qué es Runa?

Runa convierte lo que dices en **notas limpias en Markdown**. Toda la inteligencia artificial —el reconocimiento de voz y el modelo de lenguaje— **se ejecuta en la CPU de tu móvil**. Tus grabaciones y tus notas **nunca salen del dispositivo**.

> [!NOTE]
> Runa es un fork de **[Obinot](https://github.com/LexicoON/Obinot)** (a su vez fork de **[Binot](https://github.com/DENSLnetion/Binot)**) que sustituye la IA en la nube (Gemini/Groq) por el motor local de **[Open Essential](https://github.com/X0D4N/Open-Essential)** (`llama.cpp` + `whisper.cpp`). Gracias a sus autores. ❤️

---

## ✨ Funciones

| | Función | Detalle |
|:---:|---|---|
| 🎙️ | **Grabación** | En segundo plano, con forma de onda en vivo |
| 🧠 | **Transcripción local** | Whisper (small o large-v3 turbo), con idioma configurable |
| ✏️ | **Ordenar** | Corrige puntuación, mayúsculas y muletillas sin cambiar tus palabras |
| 📝 | **Resumir** | Lo importante, con **quién, cuándo y la conclusión** |
| 🧭 | **Analizar** | Puntos principales · Decisiones · Tareas · Tono (solo las secciones con contenido) |
| 💬 | **Chat con la nota** | Pregunta sobre lo que grabaste |
| 🤖 | **Modelo según la tarea** | Rápido (2B) para títulos y chat; el más grande descargado (4B) para ordenar, resumir y analizar |
| 🛡️ | **Anti-invención** | Prompts pensados para modelos pequeños: negaciones exactas, nada de datos inventados, filtro anti-bucles |
| 📝 | **Notas cortas** | Por debajo de 30/60/100 palabras solo se ordenan (con aviso opcional) |
| 📊 | **Progreso y cancelar** | *"Cargando modelo…"*, *"Leyendo parte 2 de 4…"* y botón **Cancelar** |
| 🔋 | **Ahorro de RAM** | Los modelos se liberan solos tras 90 s sin uso |
| 🏷️ | **Organización** | Etiquetas de colores, búsqueda de texto completo, papelera, copias de seguridad |
| ☁️ | **Nube opcional** | Gemini/Groq siguen disponibles si los activas tú (*IA en la nube (opcional)*) |

---

## 🧠 Modelos

Se descargan **una vez** desde *Ajustes → IA local* (o en la bienvenida). Cada fichero se verifica por **tamaño y SHA-256**.

| Tipo | Modelo | Tamaño | Uso |
|---|---|:---:|---|
| 📝 Texto | **Qwen3.5 2B** Q4_K_M ⭐ | 1,3 GB | Títulos, chat, notas cortas |
| 📝 Texto | **Qwen3.5 4B** Q4_K_M | 2,7 GB | Ordenar, resumir, analizar (recomendado con 8 GB+ de RAM) |
| 📝 Texto | Qwen3.5 0.8B Q4_K_M | 533 MB | Móviles con poca RAM |
| 🎙️ Voz | **Whisper small** q5_1 ⭐ | 190 MB | Transcripción multilingüe |
| 🎙️ Voz | Whisper large-v3 turbo q5_0 | 574 MB | Más precisión con ruido o acentos |

> [!TIP]
> Con **2B + 4B + Whisper small** (~4,2 GB) tienes lo mejor: rapidez en lo ligero y fidelidad en lo importante.

> [!IMPORTANT]
> Requiere un procesador **ARM de 64 bits con `dotprod` y `fp16`** (prácticamente cualquier móvil de gama media/alta desde 2019).

---

## 🔒 Privacidad

| | |
|---|---|
| 🎙️ Audio | Se procesa en el móvil y se guarda en el almacenamiento privado de la app |
| 🧠 IA | `llama.cpp` / `whisper.cpp` en la CPU. **Sin servidores** |
| 🌐 Internet | Solo para **descargar modelos** (Hugging Face) y **buscar actualizaciones** (GitHub). Nunca para tus notas |
| ☁️ Nube | Desactivada por defecto. Solo si tú configuras una API key y apagas *Usar IA local* |

---

## 📥 Instalación

1. Descarga el APK de **[Releases](https://github.com/BlackArchmm/Runa/releases/latest)**.
2. Instálalo y sigue la bienvenida: en **"IA en tu móvil"** pulsa *Descargar modelos recomendados*.
3. ¡Graba tu primera nota! (funciona en modo avión ✈️)

Las actualizaciones se avisan dentro de la app: *Ajustes → Actualizaciones*.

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

> [!WARNING]
> El **release** se firma con `keystore.properties` (no incluido en el repo). Sin él, usa `assembleDebug`.

---

## 🏗️ Arquitectura

| Capa | Ficheros |
|---|---|
| 🧩 Motores nativos (JNI) | `app/src/main/cpp/llama_jni.cpp`, `whisper/src/main/cpp/whisper_jni.cpp` |
| 🧠 IA local | `ai/LocalAi.kt` (carga/descarga de motores), `ai/LocalNotes.kt` (prompts, troceado, anti-bucle) |
| 📦 Modelos | `ai/LocalModels.kt` (catálogo, descargas, SHA-256), `ai/ModelDownloadService.kt` |
| 🔌 Integración | `data/providers/LocalProvider.kt` dentro del `ProviderRouter` de Obinot |
| ⚙️ UI | `ui/screens/LocalAiSettings.kt` (Ajustes → IA local y bienvenida) |

El registro detallado de cómo se construyó, paso a paso, está en **[`LOCAL.md`](LOCAL.md)**.

---

## 📜 Licencias y créditos

| Proyecto | Licencia | Fichero |
|---|---|---|
| **Runa** | MIT | [`LICENSE`](LICENSE) |
| [Obinot](https://github.com/LexicoON/Obinot) / [Binot](https://github.com/DENSLnetion/Binot) | MIT | [`LICENSE-OBINOT`](LICENSE-OBINOT) · [`README-OBINOT.md`](README-OBINOT.md) |
| [Open Essential](https://github.com/X0D4N/Open-Essential) | MIT | [`LICENSE-OPEN-ESSENTIAL`](LICENSE-OPEN-ESSENTIAL) |
| llama.cpp · whisper.cpp | MIT | [`NOTICES-OPEN-ESSENTIAL`](NOTICES-OPEN-ESSENTIAL) |
| Qwen3.5 (Alibaba Cloud) | Apache-2.0 | Se descarga aparte |
| Whisper (OpenAI) | MIT | Se descarga aparte |

---

## ✅ Checklist rápida

- [ ] Instalar el APK desde **Releases**
- [ ] Bienvenida → **Descargar modelos recomendados**
- [ ] (Opcional) *Ajustes → IA local* → descargar **Qwen3.5 4B**
- [ ] *Ajustes → IA local* → **Idioma en el que hablas**
- [ ] *Ajustes → Procesamiento con IA* → elegir **Ordenar / Resumir / Analizar** y formato
- [ ] Grabar una nota en ✈️ modo avión y comprobar que todo funciona en local
