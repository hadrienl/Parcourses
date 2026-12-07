import SwiftUI

extension ListsView {
  func menus(_ model: MenusModel) -> ListsView {
    var view = self
    view.menusModel = model
    return view
  }
}

struct MenusView: View {
  @State var model: MenusModel
  let openList: (UUID) -> Void
  @Environment(\.dismiss) private var dismiss
  @Environment(\.scenePhase) private var scenePhase
  @State private var day = Date.now
  @State private var detail: MenuEntry?
  @State private var creating = false
  @State private var name = "Menus du foyer"
  @State private var sharing = false
  @State private var email = ""
  @State private var role = "editor"
  @State private var period = false
  @State private var start = Date.now
  @State private var end = Date.now
  @State private var completing: MenuBatch?
  @State private var agents = false
  @State private var grants: [[String: String]] = []
  @State private var members: [[String: String]] = []

  var body: some View {
    NavigationStack {
      List {
        if model.offline { Text("Hors connexion · dernière version reçue").foregroundStyle(.secondary) }
        if let error = model.error { Text(error).foregroundStyle(.secondary) }
        if !model.snapshot.invitations.isEmpty {
          Section("Invitations") {
            ForEach(model.snapshot.invitations) { invite in
              VStack(alignment: .leading) {
                Text(invite.name)
                HStack {
                  Button("Accepter") {
                    Task { _ = await model.perform("invitation_accept", ["id": invite.id.uuidString]) }
                  }
                  Button("Refuser", role: .destructive) {
                    Task { _ = await model.perform("invitation_decline", ["id": invite.id.uuidString]) }
                  }
                }.buttonStyle(.bordered)
              }
            }
          }
        }
        if !model.snapshot.calendars.isEmpty {
          Picker("Calendrier", selection: $model.selected) {
            ForEach(model.snapshot.calendars) { Text($0.name).tag(Optional($0.id)) }
          }
          Section {
            DatePicker("Semaine du", selection: $day, displayedComponents: .date)
            HStack {
              Button("Précédente", systemImage: "chevron.left") {
                day = Calendar.current.date(byAdding: .day, value: -7, to: day) ?? day
              }
              Spacer()
              Button("Suivante", systemImage: "chevron.right") {
                day = Calendar.current.date(byAdding: .day, value: 7, to: day) ?? day
              }
            }.buttonStyle(.borderless)
          }
          ForEach(0..<7, id: \.self) { offset in
            let date = Calendar.current.date(byAdding: .day, value: offset, to: day) ?? day
            Section(date.formatted(.dateTime.weekday(.wide).day().month(.wide))) {
              let entries = model.snapshot.entries.filter {
                $0.calendarId == model.selected && $0.date == MenusModel.day(date)
              }
              if entries.isEmpty { Text("Aucun plat").foregroundStyle(.secondary) }
              ForEach(entries) { entry in
                Button {
                  detail = entry
                } label: {
                  VStack(alignment: .leading, spacing: 4) {
                    Text(entry.recipe.name).foregroundStyle(.primary)
                    Text(entry.servings.map { "\($0.formatted()) parts" } ?? "Parts à préciser").font(.subheadline)
                    if entry.ready { Label("Prêt à cuisiner", systemImage: "checkmark.circle") }
                    if entry.shoppingOutdated { Text("Menus modifiés depuis les courses").font(.caption) }
                  }
                }
              }
            }
          }
          Section("Courses préparées") {
            ForEach(model.snapshot.batches.filter { $0.calendarId == model.selected }) { batch in
              VStack(alignment: .leading) {
                Text("Du \(batch.startDate) au \(batch.endDate)")
                if let id = batch.listId {
                  Button("Ouvrir la liste") {
                    dismiss()
                    openList(id)
                  }
                }
                if batch.completedAt != nil {
                  Label("Achats terminés", systemImage: "checkmark.circle")
                } else if model.canWrite, batch.listId != nil {
                  Button("Déclarer les achats terminés") { completing = batch }
                }
              }
            }
          }
        } else if !model.busy {
          ContentUnavailableView(
            "Vos menus", systemImage: "calendar",
            description: Text("Créez un calendrier, puis connectez votre agent pour y ajouter des recettes."))
        }
      }
      .navigationTitle("Mes menus")
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Fermer") { dismiss() } }
        ToolbarItem(placement: .primaryAction) {
          Menu {
            Button("Nouveau calendrier", systemImage: "plus") { creating = true }
            Button("Partager", systemImage: "person.badge.plus") {
              Task {
                if let result = await model.perform("sharing"), let rows = result["members"] as? [[String: Any]] {
                  members = rows.map {
                    [
                      "id": $0["user_id"] as? String ?? "", "name": $0["name"] as? String ?? "Membre",
                      "role": $0["role"] as? String ?? "",
                    ]
                  }
                }
                sharing = true
              }
            }.disabled(
              model.calendar?.role != "owner")
            Button("Agents autorisés", systemImage: "key") { agents = true }
          } label: {
            Image(systemName: "ellipsis.circle").accessibilityLabel("Actions du calendrier")
          }
        }
        ToolbarItem(placement: .bottomBar) {
          Button("Faire les courses", systemImage: "cart") {
            start = model.calendar?.suggestedStart.map(MenusModel.date) ?? day
            end = Calendar.current.date(byAdding: .day, value: 7, to: start) ?? start
            period = true
          }.disabled(!model.canWrite || model.busy || model.offline)
        }
      }
      .refreshable {
        model.error = nil
        await model.load()
      }
      .onReceive(NotificationCenter.default.publisher(for: .syncDidChangeData)) { _ in Task { await model.load() } }
      .task(id: scenePhase) {
        guard scenePhase == .active else { return }
        while !Task.isCancelled {
          await model.load()
          try? await Task.sleep(for: .seconds(3))
        }
      }
      .alert("Nouveau calendrier", isPresented: $creating) {
        TextField("Nom", text: $name)
        Button("Créer") { Task { _ = await model.perform("calendar_create", ["name": name]) } }
        Button("Annuler", role: .cancel) {}
      }
      .sheet(item: $detail) { MenuRecipeView(entry: $0) }
      .sheet(isPresented: $sharing) { sharingSheet }
      .sheet(isPresented: $period) { periodSheet }
      .sheet(isPresented: $agents) { agentsSheet }
      .confirmationDialog(
        "Confirmer que les ingrédients sont disponibles ?",
        isPresented: Binding(get: { completing != nil }, set: { if !$0 { completing = nil } })
      ) {
        if let batch = completing {
          Button("Oui, les achats sont terminés") {
            completing = nil
            Task { _ = await model.perform("shopping_complete", ["id": batch.id.uuidString, "confirm_missing": true]) }
          }
        }
        Button("Annuler", role: .cancel) { completing = nil }
      } message: {
        Text(
          "Les plats concernés seront prêts à cuisiner. Confirmez uniquement si les ingrédients sont disponibles, même si certaines lignes ne sont pas cochées."
        )
      }
    }
  }

  private var sharingSheet: some View {
    NavigationStack {
      Form {
        TextField("Adresse e-mail", text: $email).textInputAutocapitalization(.never).keyboardType(.emailAddress)
        Picker("Rôle", selection: $role) {
          Text("Éditeur").tag("editor")
          Text("Lecteur").tag("viewer")
        }
        Text("L’invitation apparaîtra dans les menus de cette personne après connexion avec son compte e-mail.")
        Button("Inviter") {
          Task { if await model.perform("invite", ["email": email, "role": role]) != nil { sharing = false } }
        }.disabled(model.busy || !email.contains("@"))
        ForEach(Array(members.enumerated()), id: \.offset) { _, member in
          if let id = member["id"] {
            LabeledContent(member["name"] ?? "Membre", value: member["role"] == "editor" ? "Éditeur" : "Lecteur")
            Button("Retirer l’accès", role: .destructive) {
              Task {
                if await model.perform("member_remove", ["user_id": id]) != nil { members.removeAll { $0["id"] == id } }
              }
            }
          }
        }
      }.navigationTitle("Partager les menus").toolbar { Button("Fermer") { sharing = false } }
    }
  }
  private var periodSheet: some View {
    NavigationStack {
      Form {
        DatePicker("Du", selection: $start, displayedComponents: .date)
        DatePicker("Au inclus", selection: $end, in: start..., displayedComponents: .date)
        Text(
          "Tous les plats de ces dates seront inclus. La liste sera partagée avec les membres du calendrier. Les changements ultérieurs des menus ne modifieront pas cette liste."
        )
        Button("Créer la liste") {
          Task {
            if let result = await model.perform(
              "shopping_generate", ["start_date": MenusModel.day(start), "end_date": MenusModel.day(end)]),
              let value = result["list_id"] as? String, let id = UUID(uuidString: value)
            {
              period = false
              dismiss()
              openList(id)
            }
          }
        }.disabled(model.busy)
      }.navigationTitle("Faire les courses").toolbar { Button("Annuler") { period = false } }
    }
  }
  private var agentsSheet: some View {
    NavigationStack {
      List {
        Text(
          "Ajoutez le connecteur MCP Parcourses dans votre agent, puis choisissez les calendriers à autoriser lors de la connexion."
        )
        if let endpoint = model.endpoint {
          Text(endpoint.absoluteString).textSelection(.enabled)
          ShareLink("Copier ou partager l’adresse MCP", item: endpoint)
        }
        ForEach(Array(grants.enumerated()), id: \.offset) { _, grant in
          if let client = grant["client_id"] {
            Text(grant["name"] ?? client)
            Button("Révoquer", role: .destructive) {
              Task {
                _ = await model.perform("agent_revoke", ["client_id": client])
                agents = false
              }
            }
          }
        }
      }.navigationTitle("Agents autorisés").toolbar { Button("Fermer") { agents = false } }
        .task {
          // Le résultat contient aussi des booléens ; ne lire que l'identité à afficher.
          if let result = await model.perform("agent_grants"), let rows = result["grants"] as? [[String: Any]] {
            grants = rows.compactMap { row in
              (row["client_id"] as? String).map { ["client_id": $0, "name": row["client_name"] as? String ?? "Agent"] }
            }
          }
        }
    }
  }
}

private struct MenuRecipeView: View {
  let entry: MenuEntry
  @Environment(\.dismiss) private var dismiss
  var body: some View {
    NavigationStack {
      List {
        Text(entry.servings.map { "\($0.formatted()) parts" } ?? "Quantités pour une personne · parts à préciser")
        Section("Ingrédients") {
          ForEach(Array(entry.recipe.recipeIngredient.enumerated()), id: \.offset) { _, i in
            LabeledContent(i.name, value: "\((i.value * (entry.servings ?? 1)).formatted()) \(i.unit)")
          }
        }
        Section("Préparation") {
          ForEach(Array(entry.recipe.recipeInstructions.enumerated()), id: \.offset) { index, step in
            Text("\(index + 1). \(step.text)")
          }
        }
      }.navigationTitle(entry.recipe.name).toolbar { Button("Fermer") { dismiss() } }
    }
  }
}
