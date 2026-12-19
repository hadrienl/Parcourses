// Classement des erreurs de menu-images (#182). Une erreur définitive est mémorisée pour le request_id ;
// une erreur transitoire ne l'est pas, pour que l'agent puisse rejouer la même requête.
const definitive =
  /^(invalid_recipe: .*|access_denied|invalid_arguments|revision_conflict|invalid_servings|invalid_date|invalid_parts|invalid_parts_precision|entry_not_found|upload_missing|upload_expired|image_limit_reached|image_too_small|image_too_large|image_not_an_image|idempotency_conflict)$/;
const transient =
  /^(storage_failed|request_in_progress|image_unreachable|temporarily_unavailable)$/;

export type Failure = { error: string; code?: string; retryable?: true };

export function failure(e: unknown, fallback: string): Failure {
  const message = e instanceof Error ? e.message : "";
  const code = (e as { code?: unknown })?.code;
  // Erreur métier renvoyée par menus_execute : message et code conservés.
  if ((e as { business?: boolean })?.business && message) {
    return typeof code === "string"
      ? { error: message, code }
      : { error: message };
  }
  if (definitive.test(message)) return { error: message };
  return {
    error: transient.test(message) ? message : fallback,
    retryable: true,
  };
}
