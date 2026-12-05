<p align="center">
  <img src="https://img.shields.io/badge/%E1%9A%B1-Runa-0e7490?style=for-the-badge&logo=android&logoColor=white" />
  <img src="https://img.shields.io/badge/IA-100%25%20on--device-2ea44f?style=for-the-badge" />
  <img src="https://img.shields.io/badge/v1.0.0-publicada-2ea44f?style=for-the-badge" />
  <img src="https://img.shields.io/badge/Build-Parrot%20OS-00b4d8?style=for-the-badge&logo=linux&logoColor=white" />
</p>

# 🌳 Runa

> Antes "Obinot Local". Notas de voz con IA **100% en el móvil**.

Fork de **[Obinot](https://github.com/LexicoON/Obinot)** (notas de voz con IA) que cambia Gemini/Groq por **IA local en el móvil**, reutilizando el motor de **[Open Essential](https://github.com/X0D4N/Open-Essential)** (`llama.cpp` + `whisper.cpp` por JNI).

> [!NOTE]
> Ambos proyectos son **MIT** (Obinot también incluye Apache-2.0). Se pueden combinar siempre que se mantengan los ficheros `LICENSE` / `NOTICES` originales.

---

## 🗺️ Hoja de ruta

| Paso | Qué | Estado |
|:---:|---|:---:|
| 1️⃣ | Base limpia: wrapper oficial, `applicationId` propio, sin Firebase. **Compilar tal cual** | ✅ |
| 2️⃣ | Meter los motores nativos (`llama.cpp`, `whisper.cpp`) y que compilen | ✅ |
| 3️⃣ | Descarga de modelos desde Ajustes + botón "Probar motor" | ✅ |
| 4️⃣ | `LocalProvider` en el router + nombre **Runa** + icono | ✅ |
| 5️⃣ | Prompts para modelos pequeños, no inventar, troceado, idioma de voz, hilos | ✅ |
| 6️⃣a | Modelo según la tarea + clave de release + GitHub propio | ✅ |
| 6️⃣b | Ajustes plegables + zona de toque + Resumir/Analizar afinados | ✅ |
| 7️⃣ | Liberar RAM, español de España, textos de nube, 4B reformula | ✅ |
| 8️⃣ | Onboarding sin API key + progreso y cancelar + resumen más corto | ✅ |
| 9️⃣a | Anti-bucle al Ordenar, quién/cuándo/conclusión, bandera 🇪🇸 | ✅ |
| 9️⃣b | README + clave release + publicar en GitHub (`v1.0.0`) | ✅ |

---

## 🔧 Cambios del paso 1

| Cambio | Por qué |
|---|---|
| `gradlew` / `gradlew.bat` / `gradle-wrapper.jar` oficiales | El `gradlew` original era un lanzador recortado (`java -jar`) y faltaba el `.jar` |
| `applicationId` → `com.obinot.local` | Convive con Obinot original en el mismo móvil |
| Nombre → **Obinot Local** | Para distinguirla en el launcher |
| Fuera `firebase-bom` y `firebase-ai` | Declarados pero **no usados** en ningún sitio del código |
| `tools/fetch-engines.sh` | Port a bash del script de PowerShell de Open Essential (se usará en el paso 2) |

> [!WARNING]
> El build **debug** firma con `debug.keystore` en la raíz del proyecto (está en `.gitignore`, no viene en el zip). Hay que generarlo — ver checklist.

> [!IMPORTANT]
> Obinot compila contra **`android-37`** con **Gradle 9.7.1**. El wrapper descarga Gradle solo la primera vez (necesita internet).

---

## 🚀 Paso 9b — Runa sale a GitHub

| Cambio | Detalle |
|---|---|
| `README.md` nuevo | Portada de Runa: funciones, modelos, privacidad, compilar, créditos |
| `README-OBINOT.md` | El README original de Obinot, conservado (crédito) |
| `docs/runa/icon.png` | Logo para el README |
| Fuera `.github/workflows` | Los de Obinot firmaban el release con la clave **debug** y no bajaban los motores |
| `tools/publish-release.sh` | `assembleRelease` → `dist/Runa-vX.apk` → comprueba que **no** es firma debug → SHA-256 → `gh release create` |
| `.gitignore` | `build/` de todos los módulos y `/dist` |

> [!CAUTION]
> La **clave de release es para siempre**. Si la pierdes, no podrás publicar actualizaciones instalables encima: habría que desinstalar. **Haz copia** fuera del PC (USB / nube cifrada).

> [!WARNING]
> El APK debug y el release llevan **firmas distintas** → para pasar al release hay que **desinstalar Runa** (se borran notas y modelos). Exporta antes una copia desde *Ajustes → Copia de seguridad*. Los modelos se pueden volver a importar.

> [!NOTE]
> El actualizador mira `repos/BlackArchmm/Runa/releases/latest`: en cuanto exista `v1.0.0`, avisará de las siguientes versiones.

---

## 🔁 Paso 9a — Adiós a los bucles

> [!CAUTION]
> Con **Ordenar + Puntos**, el 2B repitió *"El trabajo se refiere al forjamiento de las amistades…"* ~30 veces (bucle de repetición) y además cambió el sentido ("la familia **marca la diferencia** cuando está cerca" ≠ "**va todo mal**").

| Arreglo | Detalle |
|---|---|
| ✂️ Límite proporcional | Ordenar: `caracteres / 2,4 + 64` tokens como máximo (antes 2048 fijos) |
| 🧹 Filtro anti-bucle | `clean()` elimina líneas repetidas (y lo deja en el log `OL-notes`) |
| 🌡️ Sampling | Ordenar con temperatura **0,4** y *presence* **0,3** (a 0,1 se enganchaba) |
| 🧠 Modelo | **Ordenar también usa el 4B** en notas normales. Títulos, chat y notas cortas siguen en 2B |
| 🧑‍🤝‍🧑 Resumir | Siempre **quién, cuándo y la conclusión/mensaje final** |
| 🇪🇸 Bandera | España junto a *Español* |

## 👋 Paso 8 — Onboarding local, progreso y cancelar

| Cambio | Detalle |
|---|---|
| 👋 Onboarding | La página de *proveedor + API key* ahora es **"IA en tu móvil"**: descarga Qwen 2B + Whisper small (~1,5 GB) en segundo plano. Se puede saltar |
| ⏭️ Sin verificación | El botón final ya no dice *Verificar clave*: pasa directo a la bienvenida |
| 📊 Progreso real | *Cargando Qwen3.5 4B…* · *Resumiendo…* · *Leyendo parte 2 de 4…* · *Uniendo el resumen…* · *Ordenando (parte 1 de 3)…* |
| ✖️ Cancelar | Botón **Cancelar** bajo el mensaje de carga: corta la generación en curso y las siguientes partes |
| 📝 Resumir más corto | ~40 % (< 200 palabras) · ~30 % (< 600) · 20-25 % (más largo). Solo **lo más importante de la narración** |
| ✂️ Cortes del audio | Regla nueva: ignorar palabras cortadas ("abrir la cla… …") en vez de copiarlas |

## ✨ Paso 7 — Pulido

| Cambio | Detalle |
|---|---|
| 🔋 RAM | Los modelos se **liberan solos tras 90 s sin uso** (antes ~3 GB ocupados mientras la app vivía) |
| 🇪🇸 Español de España | 88 cambios: *Tocá → Toca*, *acá → aquí*, *querés → quieres*, *agregar → añadir*… |
| 🧾 "Raw Transcript:" | Quitado (la pestaña ya dice *Transcripción*) |
| ⚠️ Errores de API key | Ahora: *"No hay IA disponible: descarga los modelos en Ajustes → IA local…"* |
| 🧠 4B reformula | Con el 4B, Resumir/Analizar usan **sus palabras** y pueden añadir **conclusiones con sentido** (*"En resumen…"*), sin inventar hechos. El 2B sigue literal |
| 🤖 Modelo automático | Se mantiene: sin 4B → todo con 2B; con 4B → Resumir/Analizar con 4B |

## 📂 Paso 6b — Ajustes más cómodos y resúmenes más completos

| Cambio | Detalle |
|---|---|
| 📂 Tarjetas plegables | *Personalización*, *IA en la nube (opcional)*, *Respaldo* y *Actualizaciones* ahora se pliegan y vienen **cerradas** |
| 👆 Zona de toque | Toda la cabecera de cada sección (de borde a borde) abre/cierra; antes solo la fila del título |
| ☁️ Renombrado | "Configuración de IA" → **IA en la nube (opcional)** |
| 📝 Resumir | Más completo (3-5 / 5-8 puntos / ~25-30 %), puede **unir ideas con conectores** pero sin inventar hechos |
| 🧭 Analizar | Puntos principales **agrupados (3-6)** y sin repetir las tareas |

> [!NOTE]
> Decisiones se queda como estaba (decisión tuya tras la prueba: "el que quiera enfadarse, esa es su decisión" vale).

## 🔐 Paso 6a — Modelo según la tarea, clave de release y GitHub

| Cambio | Detalle |
|---|---|
| 🧠 Modelo según la tarea | Ordenar, títulos y chat → modelo marcado (rápido). Resumir y Analizar → **el más grande descargado** (ej. 4B) |
| 🔗 Enlace GitHub | Ajustes → *Repositorio de GitHub* → `github.com/BlackArchmm/Runa` |
| 🔄 Actualizador | Lee `api.github.com/repos/BlackArchmm/Runa/releases/latest`, compara el **tag** con `versionName` y descarga el **APK adjunto** |
| 🔐 Firma release | `app/build.gradle.kts` lee `keystore.properties` (o variables de entorno para Actions). Alias por defecto `runa` |
| 🙈 `.gitignore` | `keystore.properties`, `*.jks`, `*.keystore` nunca se suben |

> [!CAUTION]
> **La clave de release es para siempre.** Si la pierdes, no podrás publicar actualizaciones de Runa: Android rechaza un APK firmado con otra clave. Guárdala **fuera del proyecto** y con copia de seguridad (USB, gestor de contraseñas…).

> [!WARNING]
> El APK **release** tiene otra firma que el **debug**: para pasar de uno a otro hay que **desinstalar** Runa → se pierden notas y modelos. Antes: Ajustes → Datos → **Copia de seguridad** (`.obinotbak`). Los modelos se pueden volver a copiar con root.

## ✂️ Paso 5 — Que no invente y que aguante notas largas

> [!CAUTION]
> Con los prompts de Obinot (hechos para Gemini), el 2B convirtió una nota de **30 palabras** en 3 secciones **inventando frases** que no se dijeron. Este paso lo corrige.

| Cambio | Detalle |
|---|---|
| 🧾 `ai/LocalNotes.kt` | Prompts compactos para el modo local. Regla nº 1: **solo lo que está en la transcripción** |
| 📏 Longitud proporcional | < 60 palabras → solo ordena (1 párrafo). Resumen: ≤ 3 puntos (< 200 palabras), ≤ 6 (< 600), ~25 % (más largo) |
| 🧩 Map-reduce | Notas > ~8.500 caracteres: notas por trozos de 5.000 → resumen/análisis final |
| 🧭 Analizar | Secciones *Puntos / Decisiones / Tareas / Tono* **solo si tienen contenido**, con encabezados ya traducidos (adiós "a-todos") |
| 🔁 Negaciones | Regla nueva: mantener negaciones y condiciones exactas; no añadir calificativos ("individuales") |
| ⚖️ Decisiones | Solo lo que el usuario **decidió** de forma explícita; las opiniones no cuentan |
| 📝 Notas cortas | Ajustes → IA local: *solo ordenar* (on/off), umbral **< 30 / 60 / 100** palabras y aviso opcional "Nota corta" |
| 🏷️ Título | Prompt propio (el de Obinot estaba en indonesio 😅) y limpieza de comillas/puntos |
| 🗣️ Idioma de voz | Ajustes → IA local → *Idioma en el que hablas* (por defecto el del móvil) |
| ⚡ Hilos | Ajustes → IA local → *Hilos de CPU*: Auto (`núcleos − 2`, entre 2 y 6) · 2 · 4 · 6 · 8. Cambiarlo recarga el modelo |

## ᚱ Paso 4 — Runa usa la IA local

| Cambio | Detalle |
|---|---|
| 🏷️ Nombre | **Runa** · `applicationId` `com.blackarchmm.runa` · versión `1.0.0` |
| 🌳 Icono | Árbol de la vida: adaptativo, monocromo (iconos temáticos) y splash |
| 🔌 `LocalProvider` | Provider nuevo en el `ProviderRouter` de Obinot (texto + voz) |
| 🎚️ Modo efectivo | `LocalAi.effectiveProvider()` → `3 = local` si **Usar IA local** está activo |
| 🚫 Sin nube | En modo local **no hay failover** a Gemini/Groq: nada sale del móvil |
| 🗜️ Compresión | Se salta en modo local (Whisper lee el audio original) |
| 🧮 JNI | Si prompt + salida no caben en 8192 tokens, recorta la salida en vez de fallar |
| 🔄 Actualizador | Apunta a `BlackArchmm/Runa` (antes a los releases de Obinot) |
| 📜 Créditos | "Acerca de" cita Obinot, Binot y Open Essential (MIT) |

> [!WARNING]
> Al cambiar el `applicationId`, **Runa se instala como app nueva**: no hereda notas ni modelos de "Obinot Local". Ver checklist para copiar los modelos con root.

## 🧠 Modelos elegidos (paso 3)

| Tipo | Modelo | Tamaño | Para qué |
|---|---|:---:|---|
| 📝 Texto | **Qwen3.5 2B** Q4_K_M ⭐ | 1.3 GB | Por defecto: ordenar, resumir, chat |
| 📝 Texto | Qwen3.5 4B Q4_K_M | 2.7 GB | Calidad (8 GB+ RAM) |
| 📝 Texto | Qwen3.5 0.8B Q4_K_M | 533 MB | Móviles con poca RAM |
| 🎙️ Voz | **Whisper small** q5_1 ⭐ | 190 MB | Por defecto, multilingüe |
| 🎙️ Voz | Whisper large-v3 turbo q5_0 | 574 MB | Calidad (ruido, acentos) |

> [!NOTE]
> **Sin proyector de visión** (`mmproj`): Obinot no analiza imágenes. El JNI de Open Essential ya acepta ruta vacía y tokeniza solo texto, así que no se tocó el C++.

| Fichero nuevo | Qué hace |
|---|---|
| `ai/LocalModels.kt` | Catálogo, descarga reanudable, SHA-256, importar, borrar, modelo elegido |
| `ai/ModelDownloadService.kt` | Servicio en primer plano (`dataSync`) con notificación de progreso y Cancelar |
| `ai/LocalAi.kt` | Carga el modelo elegido (`N_CTX` = 8192), `generate()`, `transcribeAudio()`, `selfTest()` |
| `ai/AudioDecode.kt` | Cualquier audio → PCM 16 kHz mono (para Whisper) |
| `ui/screens/LocalAiSettings.kt` | Sección **IA local** en Ajustes |
| `tools/verify-models.sh` | Comprueba tamaños + SHA-256 contra la API de Hugging Face |

> [!IMPORTANT]
> En este paso la app **todavía no usa** los modelos para tus notas (sigue Gemini/Groq). Eso es el paso 4.

---

## ✅ Checklist — Paso 9b

- [ ] Parche + limpieza (el zip trae `README.md` nuevo y `README-OBINOT.md`)
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso9b-parche.zip
cd ~/Obinot-Local && rm -rf .github && ls README*
```
- [ ] Clave de release (contraseña fuerte, **apúntala**)
```bash
mkdir -p ~/runa-keys && chmod 700 ~/runa-keys
keytool -genkeypair -v -keystore ~/runa-keys/runa-release.jks -alias runa \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=BlackAlphamm, O=Runa"
```
- [ ] `keystore.properties` (cambia `TU_CONTRASEÑA`)
```bash
cd ~/Obinot-Local && printf 'storeFile=%s\nstorePassword=TU_CONTRASEÑA\nkeyAlias=runa\nkeyPassword=TU_CONTRASEÑA\n' "$HOME/runa-keys/runa-release.jks" > keystore.properties
chmod 600 keystore.properties && nano keystore.properties
```
- [ ] Copia de la clave fuera del PC
```bash
cp ~/runa-keys/runa-release.jks ~/Obinot-Local/keystore.properties /media/TU_USB/
```
- [ ] Compilar y verificar (sin publicar)
```bash
bash tools/publish-release.sh --dry-run; ./gradlew --stop
```
- [ ] Copia de seguridad en la app → desinstalar → instalar release
```bash
adb uninstall com.blackarchmm.runa
adb install dist/Runa-v1.0.0.apk
```
- [ ] Repo en GitHub (la línea de `grep` debe salir **vacía**)
```bash
git init -b main && git add .
git status --short | grep -Ei "jks|keystore|local.prop|third_party/(llama|whisper)"
git commit -m "Runa 1.0.0 — notas de voz con IA 100% local"
gh auth status || gh auth login
gh repo create BlackArchmm/Runa --public --source=. --push
```
- [ ] Publicar `v1.0.0`
```bash
gh release create v1.0.0 dist/Runa-v1.0.0.apk dist/Runa-v1.0.0.apk.sha256 \
  --repo BlackArchmm/Runa --title "Runa v1.0.0" --notes "Primera versión: notas de voz con IA 100 % local."
```

---

## ✅ Checklist — Paso 9a

- [ ] Parche + compilar + instalar
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso9a-parche.zip
cd ~/Obinot-Local && ./gradlew assembleDebug; ./gradlew --stop
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] *Detalles que marcan la diferencia* → **Ordenar + Puntos** → sin repeticiones, "va todo mal" correcto
- [ ] Misma nota → **Resumir** → debe incluir el cierre ("acuérdate que así era…")

---

## ✅ Checklist — Paso 8

- [ ] Parche + compilar + instalar
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso8-parche.zip
cd ~/Obinot-Local && ./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] Probar el onboarding **sin desinstalar**: borrar datos de Runa (⚠️ borra notas; los modelos también)
```bash
adb shell pm clear com.blackarchmm.runa
```
- [ ] Reprocesar *La vida es inevitable* con **Resumir** → más corto, sin "la cla…"
- [ ] Durante el procesado: ver los mensajes de progreso y probar **Cancelar**

---

## ✅ Checklist — Paso 7

- [ ] Parche + compilar + instalar
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso7-parche.zip
cd ~/Obinot-Local && ./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] Reprocesar una nota con **Resumir** (4B) → frases propias y cortas, negaciones exactas
- [ ] Esperar ~2 min sin usar la IA → en el log: `modelos liberados tras 90 s sin uso`
```bash
adb logcat -s OL-ai
```
- [ ] Revisar que los textos digan *Toca aquí*, *quieres*, *puedes*…

---

## ✅ Checklist — Paso 6b

- [ ] Parche + compilar + instalar
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso6b-parche.zip
cd ~/Obinot-Local && ./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] Ajustes: las 4 tarjetas de arriba se pliegan y se abren tocando **en cualquier parte** de la cabecera
- [ ] Marcar **Qwen 2B** como modelo (el 4B se usará solo para Resumir/Analizar)
- [ ] Reprocesar *La vida es inevitable* con **Resumir** y con **Analizar**

---

## ✅ Checklist — Paso 6a

- [ ] Parche + probar en debug
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso6a-parche.zip
cd ~/Obinot-Local && ./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] Ajustes → IA local → **Elegir modelo según la tarea** ✅ y descargar **Qwen3.5 4B**
- [ ] Resumir una nota → en el log debe salir `texto [qwen3.5-4b, calidad]`
```bash
adb logcat -s OL-ai OL-notes OE-llama
```
- [ ] Crear la **clave de release** (te pedirá contraseña: apúntala)
```bash
mkdir -p ~/runa-keys && keytool -genkeypair -v -keystore ~/runa-keys/runa-release.jks -alias runa -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=BlackAlphamm, O=Runa"
```
- [ ] Crear `keystore.properties` (cambia `TU_CONTRASEÑA`)
```bash
cat > ~/Obinot-Local/keystore.properties <<'KEY'
storeFile=/root/runa-keys/runa-release.jks
storePassword=TU_CONTRASEÑA
keyAlias=runa
keyPassword=TU_CONTRASEÑA
KEY
chmod 600 ~/Obinot-Local/keystore.properties
```
- [ ] Copia de seguridad de la clave 🔐
```bash
cp ~/runa-keys/runa-release.jks /home/blackalpha/runa-release-BACKUP.jks
```
- [ ] Compilar release y comprobar la firma
```bash
./gradlew assembleRelease
~/Android/Sdk/build-tools/36.0.0/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```
- [ ] (Cuando quieras) Crear el repo y publicar → ver paso 6b

---

## ✅ Checklist — Paso 5

- [ ] Parche + compilar + instalar
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso5-parche.zip
cd ~/Obinot-Local && ./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] Ajustes → IA local → **Idioma en el que hablas** = Español
- [ ] Nota corta (~30 palabras) con **Resumir** → debe salir 1 párrafo, sin inventar
- [ ] Nota de 1-2 min con **Analizar** → solo secciones con contenido real
- [ ] (Opcional) Nota larga de 5-10 min → ver el troceado en el log
```bash
adb logcat -s OL-ai OL-notes OE-llama OE-whisper
```

---

## ✅ Checklist — Paso 4

- [ ] Parche + compilar + instalar
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Runa-paso4-parche.zip
cd ~/Obinot-Local && ./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] Abrir **Runa** una vez (crea su carpeta de datos) y cerrarla
- [ ] (Opcional, root) copiar los modelos de Obinot Local para no bajarlos otra vez
```bash
adb shell su -c 'mkdir -p /data/data/com.blackarchmm.runa/files/models && cp /data/data/com.obinot.local/files/models/* /data/data/com.blackarchmm.runa/files/models/ && chown -R $(stat -c %u:%g /data/data/com.blackarchmm.runa) /data/data/com.blackarchmm.runa/files/models && restorecon -R /data/data/com.blackarchmm.runa/files/models'
```
- [ ] Ajustes → **IA local** → comprobar ✅ Listo y **Usar IA local** activado
- [ ] Ajustes → modo de grabación **Accurate** (graba audio → Whisper)
- [ ] ✈️ **Modo avión** → grabar una nota → debe transcribir, poner título y ordenar
- [ ] Log en directo
```bash
adb logcat -s OL-ai OE-llama OE-whisper
```

---

## ✅ Checklist — Paso 3

- [ ] Aplicar el parche y comprobar los hashes
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Obinot-Local-paso3-parche.zip
cd ~/Obinot-Local && bash tools/verify-models.sh
```
- [ ] Compilar e instalar
```bash
./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- [ ] En la app: **Ajustes → IA local** → descargar **Qwen3.5 2B** y **Whisper small**
- [ ] Pulsar **Probar motor** → tiene que salir `✅ Texto ... "42"` y `✅ Voz ...`
- [ ] (Opcional) ver el log
```bash
adb logcat -d -s OL-ai OE-llama OE-whisper
```

---

## 🔩 Cambios del paso 2

| Fichero | Qué es |
|---|---|
| `whisper/` (módulo nuevo) | Librería Android con `whisper.cpp` → `liboe_whisper.so` |
| `app/src/main/cpp/` | Puente JNI + CMake de `llama.cpp` + `libmtmd` → `liboe_llama.so` |
| `app/.../ai/Native.kt` | Lado Kotlin del JNI (`NativeLlama`, `NativeWhisper`, `CpuCheck`) |
| `app/.../ai/EngineCheck.kt` | Al arrancar, comprueba que los dos motores cargan y lo escribe en logcat (`OL-engine`) |
| `app/build.gradle.kts` | NDK `28.2.13676358`, CMake `3.22.1`, `arm64-v8a`, `minSdk 26`, depende de `:whisper` |
| `proguard-rules.pro` | Protege las clases JNI del ofuscado en release |
| `NOTICES-OPEN-ESSENTIAL`, `LICENSE-OPEN-ESSENTIAL` | Licencias del código reutilizado |

> [!WARNING]
> Desde este paso la app es **solo `arm64-v8a`** (móviles de 64 bits con `dotprod` + `fp16`). No instalará en emuladores x86.

> [!NOTE]
> Los nombres JNI se renombraron de `Java_com_craft_capturespace_ai_*` a `Java_com_obinot_app_ai_*` para que casen con el paquete `com.obinot.app.ai`.

---

## ✅ Checklist — Paso 2

- [ ] Descomprimir el parche encima del proyecto
```bash
cd ~ && unzip -o -q /home/blackalpha/Downloads/Obinot-Local-paso2-parche.zip
```
- [ ] Bajar los motores (≈ 50 MB, verificados por SHA-256)
```bash
cd ~/Obinot-Local && bash tools/fetch-engines.sh
```
- [ ] Compilar (la primera vez el C++ tarda bastante)
```bash
./gradlew assembleDebug
```
- [ ] Comprobar que el APK lleva las dos `.so`
```bash
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep "lib/arm64"
```
- [ ] Instalar y mirar el log
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -c && adb shell monkey -p com.obinot.local 1 >/dev/null && sleep 3 && adb logcat -d -s OL-engine
```
Tiene que salir `llama.cpp: OK -> ...` y `whisper.cpp: OK -> ...` 🎯

---

## ✅ Checklist — Paso 1 (en Parrot)

```bash
# 0) Descomprimir
cd ~ && unzip -q Obinot-Local-paso1.zip && cd Obinot-Local
```

- [ ] **Toolchain** (si no lo tienes ya)
```bash
sudo apt update && sudo apt install -y openjdk-17-jdk unzip curl git || sudo apt install -y openjdk-21-jdk
mkdir -p ~/Android/Sdk/cmdline-tools && cd ~/Android/Sdk/cmdline-tools
curl -LO https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q commandlinetools-linux-*_latest.zip && mv cmdline-tools latest
echo 'export ANDROID_HOME=$HOME/Android/Sdk
export PATH=$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH' >> ~/.bashrc && source ~/.bashrc
yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-37" "build-tools;36.0.0" "ndk;28.2.13676358" "cmake;3.22.1"
cd ~/Obinot-Local
```

- [ ] **local.properties**
```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
```

- [ ] **debug.keystore**
```bash
keytool -genkeypair -v -keystore debug.keystore -storepass android -alias androiddebugkey \
  -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
```

- [ ] **Compilar**
```bash
./gradlew assembleDebug
```

- [ ] **Instalar** (móvil por USB con depuración activada)
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- [ ] Abre **Obinot Local** y comprueba que arranca → pásame el resultado (o el error) y vamos al **paso 2** 🚀
