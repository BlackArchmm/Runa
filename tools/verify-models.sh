#!/usr/bin/env bash
# Comprueba que el tamaño y el SHA-256 fijados en LocalModels.kt coinciden con lo que
# publica Hugging Face (API /tree/main). No descarga los modelos, solo los metadatos.
# Uso (desde la raíz del proyecto):  bash tools/verify-models.sh
set -euo pipefail

KT="app/src/main/java/com/obinot/app/ai/LocalModels.kt"
[[ -f "$KT" ]] || { echo "Ejecútalo desde la raíz del proyecto (no encuentro $KT)"; exit 1; }

python3 - "$KT" <<'PY'
import json, re, sys, urllib.request
src = open(sys.argv[1], encoding="utf-8").read()
# Cada ModelFile: url ".../<repo>/resolve/main/<file>", bytes "N_NNN_L", sha "hex64"
pat = re.compile(r'"\$HF/([^"]+?)/resolve/main/([^"]+)",\s*([\d_]+)L,\s*"([0-9a-f]{64})"')
entries = pat.findall(src)
if not entries:
    print("No encontré modelos en LocalModels.kt"); sys.exit(1)
cache, bad = {}, 0
for repo, fname, size, sha in entries:
    size = int(size.replace("_", ""))
    if repo not in cache:
        with urllib.request.urlopen(f"https://huggingface.co/api/models/{repo}/tree/main", timeout=30) as r:
            cache[repo] = {e["path"]: e for e in json.load(r)}
    e = cache[repo].get(fname)
    if not e:
        print(f"❌ {fname}: no existe en {repo}"); bad += 1; continue
    rs, rh = e.get("size"), (e.get("lfs") or {}).get("oid")
    ok = rs == size and rh == sha
    bad += not ok
    print(f"{'✅' if ok else '❌'} {fname}: tamaño {'OK' if rs == size else f'{size} vs HF {rs}'}, sha256 {'OK' if rh == sha else f'distinto (HF {rh})'}")
print("\nTodo correcto 🎯" if bad == 0 else f"\n{bad} con problemas")
sys.exit(1 if bad else 0)
PY
