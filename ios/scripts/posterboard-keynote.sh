#!/usr/bin/env bash
# Mode Keynote de PosterBoard sur un simulateur démarré (#256). Sur iOS 27, la préparation de la galerie de fonds
# d'écran (`posterboardupdate.prewarm`) bloquait les lectures d'écran de XCTest jusqu'à les faire expirer. En mode
# Keynote, PosterBoard s'en tient aux fonds d'écran locaux (« not querying, just using local (keynote mode) ») : à
# l'essai du 17/12/2026, plus de mémoire envoyée au disque ni de trou dans le relevé de charge au démarrage.
#
# Usage : ios/scripts/posterboard-keynote.sh <udid>
# Le réglage s'écrit une fois les préférences de PosterBoard créées (clé StashedDeviceType), au plus 120 s après le
# démarrage ; il est ensuite relu, et le script échoue s'il n'est pas pris.
set -euo pipefail

udid=${1:?usage : $0 <udid>}
domain=com.apple.PosterBoard.unprotectedUserDefaults
plist="$HOME/Library/Developer/CoreSimulator/Devices/$udid/data/Library/Preferences/$domain.plist"

for ((i = 0; i < 120; i++)); do
  [[ -f "$plist" ]] && plutil -p "$plist" | grep -q StashedDeviceType && break
  sleep 1
done
if ((i == 120)); then
  echo "::error title=Préférences de PosterBoard indisponibles (#256)::StashedDeviceType absente après 120 s."
  exit 1
fi
echo "Préférences de PosterBoard : ${i} s d'attente"
xcrun simctl spawn "$udid" defaults write "$domain" KEYNOTE_MODE -bool true
value=$(xcrun simctl spawn "$udid" defaults read "$domain" KEYNOTE_MODE 2>/dev/null || true)
if [[ "$value" != 1 ]]; then
  echo "::error title=Mode Keynote non pris (#256)::KEYNOTE_MODE vaut « $value » au lieu de 1."
  exit 1
fi
echo "Mode Keynote de PosterBoard : actif"
