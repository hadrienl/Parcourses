import SwiftUI

/// À propos : attribution des données, confidentialité, version. Rien sur le compte (#108) : l'adresse, le prénom et
/// la déconnexion sont dans l'écran Compte. Seul un compte anonyme, qui n'a pas d'écran Compte, trouve ici « Vos
/// données » (#68).
struct AboutView: View {
  /// Absent dans les aperçus et les tests sans app : la section « Vos données » est alors masquée.
  @Environment(AccountDeletion.self) private var deletion: AccountDeletion?
  /// Absent sans serveur, dans les aperçus et les tests : le texte de confidentialité est celui d'un compte anonyme.
  @Environment(AccountSession.self) private var account: AccountSession?
  @State private var confirmsDeletion = false
  /// Lu à l'ouverture de la confirmation : une visite ouverte ajoute une phrase.
  @State private var interruptsShopping = false

  var body: some View {
    surface.marketListSurface()
  }

  private var surface: some View {
    List {
      Section {
        paragraph("Les magasins et leurs adresses viennent d'OpenStreetMap, sous licence ODbL.")
        if let url = OpenStreetMap.copyright {
          Link(destination: url) {
            Text("\(OpenStreetMap.credit) (ODbL)").padding(.vertical, Space.xs).touchTarget()
          }
          .accessibilityHint("Ouvre la page des droits d'OpenStreetMap")
          .accessibilityIdentifier("aboutOSMLink")
        }
      } header: {
        Text("Données cartographiques").foregroundStyle(Kitchen.inkMuted)
      }.kitchenRow()
      Section {
        paragraph("Parcourses ne vous suit pas et n'utilise aucun outil d'analyse tiers.")
        paragraph(
          "Pour apprendre l'ordre des rayons, Parcourses enregistre vos listes, les magasins où vous faites vos courses, l'heure de vos visites et les articles que vous cochez. "
            + (isEmailAccount
              ? "Ces données sont rattachées à votre compte : votre adresse e-mail ne sert qu'à vous connecter, et seul votre prénom est montré aux membres de vos listes."
              : "Ces données sont rattachées à un identifiant anonyme, sans nom ni e-mail.")
        )
        .accessibilityIdentifier("aboutPrivacyDetails")
        paragraph(
          "Les noms d'articles que vous saisissez restent privés. Un nom ne rejoint le catalogue commun, sans lien avec vous, qu'une fois saisi par au moins trois personnes."
        )
        paragraph(
          "Seule votre position GPS n'est pas conservée : elle sert une seule fois à trouver le magasin où vous êtes, puis elle est oubliée."
        )
        if deletion?.deletesServerData == true {
          paragraph(AboutTexts.retention(isEmailAccount: isEmailAccount))
            .accessibilityIdentifier("aboutRetention")
        }
        // Exigé par l'App Review (5.1.1(i)), pour tous les comptes, même dans un build sans serveur (lot 87.8).
        if let url = PrivacyLinks.policy {
          Link(destination: url) {
            Text("Politique de confidentialité").padding(.vertical, Space.xs).touchTarget()
          }
          .accessibilityHint("Ouvre la politique de confidentialité dans le navigateur")
          .accessibilityIdentifier("aboutPrivacyPolicyLink")
        }
      } header: {
        Text("Confidentialité").foregroundStyle(Kitchen.inkMuted)
      }.kitchenRow()
      if let deletion, !isEmailAccount {
        YourDataSection(deletion: deletion, isEmailAccount: false, isBlocked: isBlocking) {
          interruptsShopping = deletion.interruptsShopping
          confirmsDeletion = true
        }.kitchenRow()
      }
      Section {
        LabeledContent("Version", value: Self.version).foregroundStyle(Kitchen.ink).padding(.vertical, Space.xs)
      }.kitchenRow()
    }
    .accessibilityIdentifier("aboutContent")
    .font(.body)
    .ticketBackground()
    .navigationTitle("À propos")
    .navigationBarTitleDisplayMode(.inline)
    .accountDeletionConfirmation(
      $confirmsDeletion, deletion: deletion,
      message: AccountDeletionTexts.confirmation(
        deletesServerData: deletion?.deletesServerData ?? false, isEmailAccount: false,
        interruptsShopping: interruptsShopping))
  }

  /// Les longs paragraphes gardent toute leur hauteur aux tailles d’accessibilité dans les cellules de List.
  /// `kitchenRow()` retire les marges verticales de la ligne : elles sont rendues ici, pour ne pas toucher les filets.
  private func paragraph(_ text: String) -> some View {
    Text(text).foregroundStyle(Kitchen.ink).fixedSize(horizontal: false, vertical: true)
      .padding(.vertical, Space.xs)
  }

  /// Suppression ou déconnexion en cours, ou doute sans réponse : rien ne ferme l'écran sans un choix explicite.
  private var isBlocking: Bool {
    deletion?.status == .deleting || deletion?.status == .failed(.unknown) || account?.isSigningOut == true
  }

  /// Sans serveur, pas d'écran Compte : « Vos données » reste ici, quel que soit le drapeau `account.kind`.
  private var isEmailAccount: Bool { account?.isAvailable == true && account?.kind == .email }

  private static var version: String {
    let info = Bundle.main.infoDictionary
    let short = info?["CFBundleShortVersionString"] as? String ?? "1.0"
    let build = info?["CFBundleVersion"] as? String ?? "1"
    return "\(short) (\(build))"
  }
}
