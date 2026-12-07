# Validation de #158

Périmètre : conception métier consolidée de #158, architecture Supabase explicitement retenue ensuite et autorisation d’implémentation autonome reçue dans la conversation. Les anciens scénarios de serveur sur téléphone et de relais sont remplacés.

## Exigences

| Exigence | État | Preuve |
| --- | --- | --- |
| Calendrier par date civile, séquence libre de plats, sans heure imposée | IMPLEMENTED | `menus.entries`, actions `entry_create/update/delete`, ordre date/position/id dans `menus.run` |
| Consultation des sept jours, navigation et détail utilisable pour cuisiner | IMPLEMENTED | iOS `MenusView.swift`, Android `MenusScreen.kt` et `MenusDialogs.kt` |
| Édition des plats par agent, édition manuelle différée | IMPLEMENTED | Six outils dans `supabase/functions/menus-mcp/protocol.ts` ; aucun formulaire mobile de recette |
| Recette JSON standardisée, ingrédients par personne, parts par entrée | IMPLEMENTED | `shared/contracts/menu-recipe-v1.schema.json`, `menus.validate_recipe` et détails mobiles |
| Parts inconnues clarifiables par l’agent | IMPLEMENTED | Parts null affichées ; `shopping_generate` refuse `parts_required` |
| Partage par e-mail, acceptation et rôles | IMPLEMENTED | Invitations SQL, Edge `send-calendar-invitation`, écrans natifs ; quotas et envoi idempotent |
| Génération par période inclusive, suggestion après dernière période | IMPLEMENTED | `suggested_start` et `shopping_generate`, formulaires des deux apps |
| Liste nommée selon période, multiplication et regroupement compatibles | IMPLEMENTED | Transaction SQL, calcul numeric exact, normalisation g/ml/pièces ; 33 tests pgTAP |
| Partage automatique des listes générées | IMPLEMENTED | `menus.inherited_members`, ajout lors acceptation, retrait sans enlever les accès directs préexistants |
| Courses terminées → plats prêts à cuisiner | IMPLEMENTED | `shopping_complete`, confirmation des ingrédients disponibles, statut dérivé des révisions couvertes |
| Modification après courses signalée, anciennes listes conservées | IMPLEMENTED | Révision + `sources`, `shopping_outdated`, tests d’instantané |
| Endpoint Supabase accessible téléphone fermé | IMPLEMENTED | Edge `menus-mcp` lit/écrit en base ; aucun relais ni dépendance au téléphone |
| OAuth avec choix explicite des calendriers et révocation | IMPLEMENTED | `site/oauth/`, PKCE Supabase Auth, `agent_grants`, révocation dans les apps |
| Séparation des jetons agents et mobiles | IMPLEMENTED | Hook `menu_agent`, absence d’accès direct tables/anciennes RPC ; tests réels et pgTAP |
| Réessais sans doublons et conflits de révision | IMPLEMENTED | UUID et résultat transactionnel, cache d’intention mobile, `expected_revision` |
| Actualisation visible et rattrapage hors connexion | IMPLEMENTED | Lecture toutes les 3 secondes au premier plan, cache par compte purgé à la déconnexion ; lectures authentifiées |
| Validation depuis l’interface de Claude Desktop | PARTIAL | OAuth/PKCE/MCP réels validés par script ; connexion interactive de Claude avec le compte utilisateur restant à effectuer |

## Vérifications réalisées

- 33 assertions SQL réussies, après deux applications successives des migrations dans une transaction annulée. Incluent plusieurs plats, conversion kg/g, parts inconnues, instantané, invitation/acceptation, lecteur et consentements.
- 8 tests Deno réussis : protocole MCP et invitations, dont absence d’envoi sans autorisation et échappement HTML.
- Parcours hébergé réel réussi : compte et client OAuth éphémères, PKCE, consentement, rôle isolé, CRUD MCP, idempotence, lecture mobile RPC, génération 750 g, statut prêt, révocation ; nettoyage des données effectué. Aucun e-mail envoyé par ce test.
- 37 tests de configuration Auth réussis.
- 740 tests Android des modules app/network/data/lists : aucun échec ; 18 scénarios d’intégration non configurés ignorés. Build et detekt finaux réussis ; Spotless exécuté.
- Build iOS Release signé réussi ; deux tests du contrat des menus réussis sur le simulateur dédié. Swift-format vérifié sur les fichiers concernés.
- Contrat TypeScript régénéré dans une base locale isolée, vérificateur de contrat partagé réussi. SQLfluff et lint SQL `public,menus` réussis.
- Installation iOS réussie sur l’iPhone physique. Lancement automatique refusé lorsque l’appareil était verrouillé.
- Installation et ouverture Android réussies avec package d’aperçu `eu.hadrien.parcourses.menus158`. Mise à jour directe impossible à cause de la signature de l’app Play ; installation existante préservée. La vue Menus a été ouverte ; elle demande un compte e-mail dans cette installation neuve.

## Limites de validation

Le parcours connecté complet dans les interfaces natives et dans Claude Desktop n’a pas été exécuté avec le compte personnel de l’utilisateur. Le backend correspondant est validé avec des identités éphémères. La livraison n’affirme donc pas une recette interactive de Claude terminée.

Le partage e-mail est testé avec fournisseur simulé ; aucun message de test n’a été envoyé à une personne réelle. Il réutilise la configuration Resend existante du projet.

## Revue de sécurité

Les autorisations sont revérifiées dans la RPC à chaque appel, y compris les sessions révoquées et les membres retirés. Aucun secret serveur dans les clients. Tables privées sous RLS et sans privilèges clients ; la RPC publique privilégiée constitue l’API gardée. Les avertissements hébergés sur RPC SECURITY DEFINER et tables RLS sans policy correspondent à cette frontière volontaire ; ils ne justifient pas d’ouvrir les tables. Les contrôles SQL de la base isolée ne signalent aucune alerte de sécurité.

## Verdict

Fonctionnalité implémentée et validée techniquement ; recette interactive finale de Claude et des deux apps connectées encore partielle. Aucun changement sur main ni publication sur les stores.

## Analyse SonarCloud

Le POC local abandonné est exclu de l’analyse de production. Les quatre migrations restent analysées ; seules leurs répétitions de fonctions nécessaires au déploiement incrémental sont exclues de la mesure de duplication. Le challenge public `WWW-Authenticate: Bearer resource_metadata=…` a été signalé comme un secret ; le challenge est construit explicitement à partir du schéma HTTP et du paramètre de découverte (aucun jeton ne figure dans cette valeur).
