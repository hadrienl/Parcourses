import Foundation
import Supabase

// Signalement et blocage (#173 §4) : Edge Function `report-content`, RPC `block_user` et `invitation_sender`.
extension SupabaseGateway {
  func reportContent(kind: ContentReportKind, targetId: UUID, block: Bool) async throws -> ContentReportResult {
    try await sharing {
      let data = try await self.postFunction(
        self.reportContentURL, body: ReportContentBody(kind: kind.rawValue, targetId: targetId, block: block))
      let wire = try JSONDecoder().decode(ReportContentWire.self, from: data)
      return ContentReportResult(reportId: wire.reportId, notified: wire.notified)
    }
  }

  func blockUser(userId: UUID) async throws {
    try await sharing {
      _ = try await self.rest.rpc("block_user", params: SharingRPCParameters(userId: userId)).execute()
    }
  }

  func invitationSender(invitationId: UUID) async throws -> UUID {
    try await sharing {
      try await self.rest.rpc("invitation_sender", params: SharingRPCParameters(invitationId: invitationId))
        .execute().value
    }
  }

  /// POST vers une Edge Function (`send-invitation`, `report-content`) avec le jeton de la session : corps d'une
  /// réponse 2xx, sinon `SharingRequestError` portant l'`error` relayé par la fonction.
  func postFunction(_ url: URL, body: some Encodable) async throws -> Data {
    let token = try await client.auth.session.accessToken
    var request = URLRequest(url: url)
    request.httpMethod = "POST"
    request.timeoutInterval = 20
    request.setValue(publishableKey, forHTTPHeaderField: "apikey")
    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = try JSONEncoder().encode(body)
    let (data, response) = try await URLSession.shared.data(for: request)
    guard let http = response as? HTTPURLResponse else { throw SharingRequestError(error: "rpc_failed") }
    guard (200..<300).contains(http.statusCode) else {
      // Erreur relayée par la fonction (`{ error, code }`) ; sans corps lisible, seul le statut parle.
      throw SharingRequestError(error: Self.functionError(data: data, status: http.statusCode))
    }
    return data
  }

  /// `error` d'une réponse d'erreur d'Edge Function ; à défaut, `unauthorized` (401) ou `rpc_failed`.
  static func functionError(data: Data, status: Int) -> String {
    let body = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    return body?["error"] as? String ?? (status == 401 ? "unauthorized" : "rpc_failed")
  }
}
