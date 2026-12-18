#!/usr/bin/env bash
# Copie le dictionnaire des catégories de shared/categories/, et le catalogue des photos standard de shared/catalog/
# (#182, #226), vers les ressources de :core:categorizer.
# Avec --check, n'écrit rien et échoue si la copie embarquée diffère de la source (utilisé en CI).
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
src="$root/shared/categories"
dst="$root/android/core/categorizer/src/main/resources/fr/parcourses/core/categorizer"
files=(categories.json normalization.json keywords.fr.json spoken-entry.fr.json)
catalog="$root/shared/catalog/photos.fr.json"
if [[ "${1:-}" == "--check" ]]; then
  status=0
  for f in "${files[@]}"; do
    cmp -s "$src/$f" "$dst/$f" || { echo "::error::$f diffère de shared/categories (lancer android/scripts/sync-categories.sh)"; status=1; }
  done
  cmp -s "$catalog" "$dst/photos.fr.json" || { echo "::error::photos.fr.json diffère de shared/catalog (lancer android/scripts/sync-categories.sh)"; status=1; }
  exit $status
fi
for f in "${files[@]}"; do cp "$src/$f" "$dst/$f"; done
cp "$catalog" "$dst/photos.fr.json"
