#!/usr/bin/env bash
# Relève les outils d'un job de la CI iOS (#188) : version de Xcode et, si un simulateur est donné, son runtime.
# La preuve qu'un contenu est validé ne vaut que pour ces versions (.github/scripts/ios_ci_proof.py).
#
# Usage : ios/scripts/tool-versions.sh <job> <runner> <fichier de sortie> [udid]
set -euo pipefail

job=${1:?job}
runner=${2:?runner}
out=${3:?fichier de sortie}
udid=${4:-}

# Relevé vide d'abord : s'il échoue plus bas, il remplace celui d'une tentative précédente au lieu de le laisser valoir.
jq -n --arg job "$job" '{job: $job, outils: {}}' > "$out"
xcode=$(xcodebuild -version | paste -sd ' ' -)
simulator=""
if [[ -n "$udid" ]]; then
  runtime=$(xcrun simctl list devices -j |
    jq -er --arg u "$udid" '.devices | to_entries[] | select(any(.value[]; .udid == $u)) | .key')
  simulator=$(xcrun simctl list runtimes -j |
    jq -er --arg r "$runtime" '.runtimes[] | select(.identifier == $r) | "\(.version) \(.buildversion)"')
fi
jq -n --arg job "$job" --arg runner "$runner" --arg xcode "$xcode" --arg simulator "$simulator" \
  '{job: $job, outils: ({"\($runner)/xcode": $xcode}
    + (if $simulator == "" then {} else {"\($runner)/simulateur": $simulator} end))}' | tee "$out"
