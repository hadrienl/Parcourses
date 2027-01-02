#!/usr/bin/env bash
# Vérifie, après `assembleRelease`, que R8 n'a pas renommé les classes dont le nom est lu à l'exécution (A12).
# Règles : celles de WorkManager (noms des workers), core/network/consumer-rules.pro et app/proguard-rules.pro.
set -euo pipefail

cd "$(dirname "$0")/.."
mapping="${1:-app/build/outputs/mapping/release/mapping.txt}"
[[ -f "$mapping" ]] || { echo "Mapping R8 introuvable : $mapping (lancer assembleRelease)" >&2; exit 1; }

# Classes attendues sous leur nom d'origine, avec la raison.
kept=(
  "fr.parcourses.core.data.sync.ListSyncWorker"                         # nom enregistré par WorkManager
  "fr.parcourses.app.RecipeFavoriteWorker"                             # idem (#235)
  "fr.parcourses.app.RecipeStartWorker"                                # idem (#225)
  "fr.parcourses.app.RecipeStartRefreshWorker"                         # idem (#230)
  "com.google.crypto.tink.shaded.protobuf.InvalidProtocolBufferException" # AeadSource.isCorruptionProof
  "com.googlecode.tesseract.android.TessBaseAPI"                       # nom cherché par son code natif (#423)
)

status=0
for class in "${kept[@]}"; do
  line=$(grep -F -- "$class -> " "$mapping" | grep -v '^ ' | head -n 1 || true)
  if [[ -z "$line" ]]; then
    echo "Absente du mapping : $class" >&2
    status=1
  elif [[ "$line" != "$class -> $class:" ]]; then
    echo "Renommée par R8 : $line" >&2
    status=1
  fi
done
# Méthode appelée par le code natif de Tesseract seulement : R8 la retirerait sans sa règle (#423).
if ! grep -qE "void onProgressValues\(.*\).* -> onProgressValues$" "$mapping"; then
  echo "Retirée ou renommée par R8 : TessBaseAPI.onProgressValues" >&2
  status=1
fi
[[ $status -eq 0 ]] && echo "Noms gardés par R8 : ${#kept[@]}/${#kept[@]}"
exit $status
