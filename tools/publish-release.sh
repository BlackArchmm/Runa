#!/usr/bin/env bash
# Compila el APK release firmado de Runa y lo publica en GitHub Releases.
# Uso: bash tools/publish-release.sh            (versión = versionName de app/build.gradle.kts)
#      bash tools/publish-release.sh --dry-run  (compila y verifica, no publica)
set -euo pipefail
cd "$(dirname "$0")/.."

DRY=0; [[ "${1:-}" == "--dry-run" ]] && DRY=1
REPO="BlackArchmm/Runa"

[[ -f keystore.properties ]] || { echo "❌ Falta keystore.properties (ver README/LOCAL.md)"; exit 1; }
[[ -d third_party/llama.cpp && -d third_party/whisper.cpp ]] || { echo "❌ Faltan motores: bash tools/fetch-engines.sh"; exit 1; }

VER=$(grep -oP 'versionName\s*=\s*"\K[^"]+' app/build.gradle.kts)
TAG="v$VER"
echo "▶ Runa $TAG"

./gradlew --no-daemon assembleRelease
APK_SRC=$(ls app/build/outputs/apk/release/*release*.apk | grep -v unsigned | head -1)
[[ -n "$APK_SRC" ]] || { echo "❌ No hay APK release firmado"; exit 1; }

mkdir -p dist
APK="dist/Runa-$TAG.apk"
cp "$APK_SRC" "$APK"

APKSIGNER=$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)
if [[ -n "$APKSIGNER" ]]; then
  "$APKSIGNER" verify --print-certs "$APK" | grep -E "Signer #1 certificate (DN|SHA-256)"
  if "$APKSIGNER" verify --print-certs "$APK" | grep -q "CN=Android Debug"; then
    echo "❌ Firmado con la clave DEBUG. Revisa keystore.properties"; exit 1
  fi
else
  echo "⚠️  apksigner no encontrado; no se verifica la firma"
fi
sha256sum "$APK" | tee "$APK.sha256"

if [[ $DRY -eq 1 ]]; then echo "✅ dry-run: $APK listo, no publicado"; exit 0; fi

command -v gh >/dev/null || { echo "❌ Instala gh (GitHub CLI)"; exit 1; }
gh release create "$TAG" "$APK" "$APK.sha256" \
  --repo "$REPO" --title "Runa $TAG" \
  --notes "Runa $TAG — notas de voz con IA 100 % local. SHA-256 del APK en el .sha256 adjunto."
echo "✅ Publicado: https://github.com/$REPO/releases/tag/$TAG"
