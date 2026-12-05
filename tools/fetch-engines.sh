#!/usr/bin/env bash
# Port a Linux de tools/fetch-engines.ps1 (Open Essential).
# Descarga llama.cpp y whisper.cpp en las versiones fijadas, comprueba SHA-256
# y los descomprime en third_party/.
# Uso (desde la raíz del proyecto):  bash tools/fetch-engines.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TP="$ROOT/third_party"
mkdir -p "$TP"

# nombre|tag|carpeta dentro del zip|sha256
PINS=(
  "llama.cpp|v1.0.0|llama.cpp-1.0.0|b8d90ec2be080e8834d05e4449793160d68d62518f614be4248d380f3b7c118b"
  "whisper.cpp|v1.9.5|whisper.cpp-1.9.5|7a7a73071939f16bc028ad2f713f16f26e37afb6cc155d0f19e3d65705d2b1d9"
)
SKIP=(docs models .github .gemini .pi skills benches media gguf-py conversion .devops ci bindings samples)

for pin in "${PINS[@]}"; do
  IFS='|' read -r name tag dir sha <<< "$pin"
  target="$TP/$name"
  if [[ -d "$target" ]]; then echo "[=] $name ya existe, se salta"; continue; fi

  tmp="$(mktemp -d)"
  zip="$tmp/$name.zip"
  echo "[*] Descargando $name $tag..."
  curl -fL --retry 3 -A build-client -o "$zip" "https://github.com/ggml-org/$name/archive/refs/tags/$tag.zip"

  got="$(sha256sum "$zip" | awk '{print $1}')"
  if [[ "$got" != "$sha" ]]; then
    echo "[!] $name $tag: SHA-256 $got no coincide con $sha" >&2
    rm -rf "$tmp"; exit 1
  fi

  unzip -q "$zip" -d "$tmp"
  mkdir -p "$target"
  for entry in "$tmp/$dir"/* "$tmp/$dir"/.[!.]*; do
    [[ -e "$entry" ]] || continue
    base="$(basename "$entry")"
    if [[ -d "$entry" ]] && printf '%s\n' "${SKIP[@]}" | grep -qx "$base"; then continue; fi
    cp -a "$entry" "$target/"
  done
  rm -rf "$tmp"
  echo "[+] $name $tag verificado y descomprimido"
done
