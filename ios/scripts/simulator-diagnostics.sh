#!/usr/bin/env bash
# Diagnostic du simulateur après les tests UI (#256). Lit un journal du simulateur au format compact de `log show`
# (`--style compact`) et résume les événements du simulateur susceptibles d'expliquer un échec des tests UI :
# - appuis perdus : « *** unknown digitizer » dans backboardd. XCTest branche un écran tactile virtuel à chaque appui ;
#   quand deux fils de backboardd l'enregistrent en même temps, le doigt levé part dans un second état tactile et
#   l'appui est annulé (deux cas sur iOS 18 le 17/12/2026, un sur des centaines d'appuis) ;
# - préparation des fonds d'écran (`posterboardupdate.prewarm`) : pendant elle, sur iOS 27, les lectures d'écran de
#   XCTest se sont bloquées jusqu'à expirer ;
# - mode Keynote de PosterBoard, réglé à la préparation du simulateur pour alléger cette tâche ;
# - lectures d'écran bloquées : pause de plus de 3 s entre deux lignes de XCTest d'un même fil de l'app, au milieu de
#   la lecture d'un élément (« faulted in », « Fetching AX attributes »…), et délais du fil principal dépassés
#   (« XCTPerformOnMainRunLoop work timed out »). Aucune pause de ce type dans les journaux sains étudiés ; 14, jusqu'à
#   10 s, pendant le blocage du 17/12/2026 à 02:36 (run 49812396688).
#
# Usage : ios/scripts/simulator-diagnostics.sh <journal> [résumé]
# Le résumé Markdown va dans le fichier donné (par défaut la sortie standard). Chaque appui perdu donne aussi une
# annotation `::warning::` sur la sortie standard, visible dans la PR.
set -euo pipefail

log=${1:?usage : $0 <journal> [résumé]}
summary=${2:-/dev/stdout}

program=$(
  cat <<'AWK'
# Format compact : « 2026-12-17 03:01:37.610 E  backboardd[11202:19046] [catégorie] message »
function seconds(t,   h) { split(t, h, ":"); return h[1] * 3600 + h[2] * 60 + h[3] }
function hms(t) { return substr(t, 1, 8) }
function list(a, n,   s, i) {
  s = ""
  for (i = 1; i <= n && i <= 10; i++) s = s (i > 1 ? ", " : "") hms(a[i])
  return n > 10 ? s ", …" : s
}

$4 ~ /^backboardd\[/ && /digitizer attached/ { taps++ }
$4 ~ /^backboardd\[/ && /\*\*\* unknown digitizer/ { lost[++nlost] = $2 }
/Handling launch for posters task: \[com\.apple\.springboard\.posterboardupdate\.prewarm/ { pstart[++nps] = $2 }
/PosterBoardUpdate completed/ && /posterboardupdate\.prewarm/ { pend[++npe] = $2 }
/keynote mode/ { keynote++ }
/XCTPerformOnMainRunLoop work timed out/ { mainto++ }

# Lignes de XCTest écrites dans l'app, par fil (« Parcourses[23480:11d26] ») ; le Runner et testmanagerd sont exclus.
/\[com\.apple\.dt\.xctest/ && $4 !~ /^(testmanagerd|[^[]*-Runner)\[/ {
  t = seconds($2); th = $4
  d = t - last[th]
  if ($1 != day[th] && d < 0) d += 86400
  if (mid[th] && d > slow) {
    nstall++
    if (!firststall) firststall = $2
    laststall = $2
    if (d > maxstall) maxstall = d
  }
  mid[th] = ($0 ~ /faulted in|Fetching AX attributes|Computed elementType|elementOrHash\.elementID: [0-9.]+ \(AX element/)
  last[th] = t; day[th] = $1; xclines++
}

END {
  print "### Simulateur (#256)\n" > summary
  print "| Mesure | Valeur |" > summary
  print "| --- | --- |" > summary
  printf "| Appuis transmis par XCTest | %d |\n", taps > summary
  printf "| Appuis perdus par le simulateur | %s |\n", nlost ? nlost " (UTC : " list(lost, nlost) ")" : "aucun" > summary
  printf "| Préparation des fonds d’écran | %s |\n", \
    nps ? nps " lancement(s) à " list(pstart, nps) (npe ? ", fin à " list(pend, npe) : ", fin non vue") : "non lancée" > summary
  printf "| Mode Keynote vu par PosterBoard | %s |\n", keynote ? "oui (" keynote " fois)" : "non" > summary
  printf "| Pauses de plus de %d s pendant une lecture d’écran | %s |\n", slow, \
    nstall ? nstall ", de " hms(firststall) " à " hms(laststall) ", jusqu’à " sprintf("%.1f", maxstall) " s" \
           : (xclines ? "aucune" : "journal de XCTest absent") > summary
  printf "| Délais du fil principal dépassés (XCTest) | %d |\n", mainto > summary
  print "" > summary
  for (i = 1; i <= nlost; i++)
    printf "::warning title=Appui perdu par le simulateur (#256)::À %s UTC, backboardd a enregistré deux fois l’écran tactile de XCTest et annulé l’appui. Ce signal peut expliquer un échec juste après cet appui.\n", hms(lost[i])
  if (nstall)
    printf "::warning title=Lectures d’écran bloquées (#256)::%d pause(s) de plus de %d s pendant une lecture d’écran, de %s à %s UTC.\n", nstall, slow, hms(firststall), hms(laststall)
}
AWK
)
awk -v slow=3 -v summary="$summary" "$program" "$log"
