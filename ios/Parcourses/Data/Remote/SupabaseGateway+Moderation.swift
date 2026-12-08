import Foundation
import Supabase

// Signalement et blocage (#173 §4) : Edge Function `report-content` et RPC `block_user`.
extension SupabaseGateway {
  func reportContent(kind: ContentReportKind, targetId: UUID, block: Bool) async throws -> ContentReportResult {
    try await sharing {
      let token = try await self.client.auth.session.accessToken
      var request = URLRequest(url: self.reportContentURL)
      request.httpMethod = "POST"
      request.timeoutInterval = 20
      request.setValue(self.publishableKey, forHTTPHeaderField: "apikey")
      request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
      request.setValue("application/json", forHTTPHeaderField: "Content-Type")
      request.httpBody = try JSONEncoder().encode(
        ReportContentBody(kind: kind.rawValue, targetId: targetId, block: block))
      let (data, response) = try await URLSession.shared.data(for: request)
      guard let http = response as? HTTPURLResponse else { throw SharingRequestError(error: "rpc_failed") }
      guard (200..<300).contains(http.statusCode) else {
        // Erreur relayée par la fonction (`{ error, code }`) ; sans corps lisible, seul le statut parle.
        throw SharingRequestError(error: Self.functionError(data: data, status: http.statusCode))
      }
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

  /// `error` d'une réponse d'erreur d'Edge Function ; à défaut, `unauthorized` (401) ou `rpc_failed`.
  static func functionError(data: Data, status: Int) -> String {
    let body = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    return body?["error"] as? String ?? (status == 401 ? "unauthorized" : "rpc_failed")
  }
}
