// Vecteurs de la connexion d'un agent (#158, lot 1) relus depuis le disque, comme le font iOS et Android.

import * as connection from "./agent_connection.ts";
import { runVectors } from "./vector_runner.ts";

runVectors("AgentConnection", new URL("../test-vectors/agent-connection/", import.meta.url), {
  claudeURL: connection.claudeURL,
  codexCommand: connection.codexCommand,
  codexTokenCommand: connection.codexTokenCommand,
  codexTokenConfig: connection.codexTokenConfig,
  pairingCode: connection.pairingCode,
  pairingLink: connection.pairingLink,
});
