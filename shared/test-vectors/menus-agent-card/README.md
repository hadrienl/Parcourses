# Vecteurs de la carte « agent » des Menus vides (#385)

Règles et textes communs à iOS et Android (`MenusAgentCard`). Référence : `shared/reference/menus_agent_card.ts`.
Même format que `agent-connection/` ; les tests des apps lisent **tous** les fichiers et échouent sur une fonction inconnue.

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `card(agents, calendar, entries)` | État, titre, texte, bouton et agent à autoriser ; `null` : pas de carte. `agents: null` : champ absent de `snapshot`, donc inconnu |
| `002` | `grantCalendars(agent, calendarId)` | Liste complète des droits à envoyer avec `agent_grant` |
| `003` | `firstMealWeek(wasEmpty, dates, shownWeek, today)` | Lundi à afficher à l'arrivée des premiers plats ; `null` : ne pas bouger |
