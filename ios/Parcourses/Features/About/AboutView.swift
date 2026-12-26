import SwiftUI

/// À propos : couleurs du mois (#285), attribution des données, confidentialité, version. Rien sur le compte (#108) :
/// l'adresse, le prénom, la déconnexion et la suppression des données sont dans Compte, Connexion utilisateur (#336).
struct AboutView: View {
  /// Absent dans les aperçus et les tests sans app : la durée de conservation est alors masquée.
  @Environment(AccountDeletion.self) private var deletion: AccountDeletion?
  /// Absent sans serveur, dans les aperçus et les tests : le texte de confidentialité est celui d'un compte anonyme.
  @Environment(AccountSession.self) private var account: AccountSession?

  var body: some View {
    surface.marketListSurface()
  }

  private var surface: some View {
    List {
      MonthlyColorsSetting()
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
      }.kitchenRow().id(sectionID("map"))
      Section {
        paragraph("Parcourses ne vous suit pas et n'utilise aucun outil d'analyse tiers.")
        paragraph(
          "Pour apprendre l'ordre des rayons, Parcourses enregistre vos listes, les magasins où vous faites vos courses, l'heure de vos visites et les articles que vous cochez. "
            + (isEmailAccount
              ? "Ces données sont rattachées à votre compte : votre adresse e-mail sert à vous connecter et à recevoir les invitations et les messages sur votre compte, et seul votre prénom est montré aux membres de vos listes."
              : "Ces données sont rattachées à un identifiant anonyme, sans nom ni e-mail.")
        )
        .accessibilityIdentifier("aboutPrivacyDetails")
        paragraph(
          "Les noms d'articles que vous saisissez restent privés. Un nom ne rejoint le catalogue commun, sans lien avec vous, qu'une fois saisi par au moins trois personnes."
        )
        paragraph(
          "Vos coordonnées GPS ne sont pas conservées : elles servent à trouver le magasin où vous êtes, puis elles sont oubliées."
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
      }.kitchenRow().id(sectionID("privacy"))
      // Contact publié et règles (#173, App Review 1.2), pour tous les comptes, même sans serveur.
      Section {
        paragraph(ModerationTexts.contactBody)
          .accessibilityIdentifier("aboutContactBody")
        if let url = ModerationLinks.contact {
          Link(destination: url) {
            Label(ModerationLinks.contactAddress, systemImage: "envelope").padding(.vertical, Space.xs).touchTarget()
          }
          .accessibilityLabel("Écrire à \(ModerationLinks.contactAddress)")
          .accessibilityHint("Ouvre un nouvel e-mail")
          .accessibilityIdentifier("aboutContactLink")
        }
        if let url = ModerationLinks.rules {
          Link(destination: url) {
            Text(ModerationTexts.rulesLink).padding(.vertical, Space.xs).touchTarget()
          }
          .accessibilityHint("Ouvre les règles d'utilisation dans le navigateur")
          .accessibilityIdentifier("aboutRulesLink")
        }
      } header: {
        Text(ModerationTexts.contactTitle).foregroundStyle(Kitchen.inkMuted)
      }.kitchenRow().id(sectionID("contact"))
      Section {
        LabeledContent("Version", value: Self.version).foregroundStyle(Kitchen.ink).padding(.vertical, Space.xs)
      }.kitchenRow().id(sectionID("version"))
    }
    .accessibilityIdentifier("aboutContent")
    .font(.body)
    .ticketBackground()
    .navigationTitle("À propos")
    .navigationBarTitleDisplayMode(.inline)
  }

  /// `List` garde la teinte des filets déjà affichés : une section change d'identité avec les couleurs du mois (#285). Pas
  /// celle du réglage, dont l'interrupteur doit finir son animation.
  private func sectionID(_ name: String) -> String { "\(name)-\(MonthlyTheme.shared.look.palette.rawValue)" }

  /// Les longs paragraphes gardent toute leur hauteur aux tailles d’accessibilité dans les cellules de List.
  /// `kitchenRow()` retire les marges verticales de la ligne : elles sont rendues ici, pour ne pas toucher les filets.
  private func paragraph(_ text: String) -> some View {
    Text(text).foregroundStyle(Kitchen.ink).fixedSize(horizontal: false, vertical: true)
      .padding(.vertical, Space.xs)
  }

  /// Sans serveur, aucun compte e-mail, quel que soit le drapeau `account.kind`.
  private var isEmailAccount: Bool { account?.isAvailable == true && account?.kind == .email }

  private static var version: String {
    let info = Bundle.main.infoDictionary
    let short = info?["CFBundleShortVersionString"] as? String ?? "1.0"
    let build = info?["CFBundleVersion"] as? String ?? "1"
    return "\(short) (\(build))"
  }
}
