#!/usr/bin/env bash
# Copie le dictionnaire des catégories de shared/categories/, et le catalogue des photos standard (#182) de
# shared/catalog/photos.fr.json, vers les ressources du paquet Domain.
# Avec --check, n'écrit rien et échoue si la copie embarquée diffère de la source (utilisé en CI).
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
src="$root/shared/categories"
dst="$root/ios/Packages/Domain/Sources/Domain/Dictionary"
files=(categories.json normalization.json keywords.fr.json spoken-entry.fr.json)
photos="$root/shared/catalog/photos.fr.json"
if [[ "${1:-}" == "--check" ]]; then
  status=0
  for f in "${files[@]}"; do
    cmp -s "$src/$f" "$dst/$f" || { echo "::error::$f diffère de shared/categories (lancer ios/scripts/sync-categories.sh)"; status=1; }
  done
  cmp -s "$photos" "$dst/photos.fr.json" || { echo "::error::photos.fr.json diffère de shared/catalog (lancer ios/scripts/sync-categories.sh)"; status=1; }
  exit $status
fi
for f in "${files[@]}"; do cp "$src/$f" "$dst/$f"; done
cp "$photos" "$dst/photos.fr.json"
