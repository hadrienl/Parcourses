import AppIntents
import SwiftUI
import WidgetKit

/// Minuteurs de recette en cours (#308). Un widget iOS ne défile pas librement : « Suivant » passe au minuteur d'après,
/// la grande taille en liste quatre. Android : `RecipeTimersWidget`, qui défile seul.
struct RecipeTimersWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: RecipeTimersSnapshot.widgetKind, provider: RecipeTimersProvider()) { entry in
      RecipeTimersWidgetView(entry: entry)
        .containerBackground(Kitchen.canvas, for: .widget)
    }
    .configurationDisplayName("Minuteurs de recette")
    .description("Le temps restant de vos étapes en cours.")
    .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
  }
}

nonisolated struct RecipeTimersEntry: TimelineEntry {
  let date: Date
  let timers: [RecipeTimerSummary]
  /// Position du minuteur montré en petite et moyenne taille.
  let index: Int

  init(date: Date, timers: [RecipeTimerSummary], selected: RecipeTimerSelection?) {
    self.date = date
    self.timers = timers
    index = selected?.index(in: timers, at: date) ?? 0
  }

  var current: RecipeTimerSummary? { timers.indices.contains(index) ? timers[index] : nil }
  var next: RecipeTimerSummary? { timers.count > 1 ? timers[(index + 1) % timers.count] : nil }
}

nonisolated struct RecipeTimersProvider: TimelineProvider {
  func placeholder(in context: Context) -> RecipeTimersEntry { Self.sample }

  func getSnapshot(in context: Context, completion: @escaping (RecipeTimersEntry) -> Void) {
    completion(context.isPreview ? Self.sample : Self.entries(now: .now)[0])
  }

  /// Le décompte avance seul ; un état de plus à chaque fin, puis à son retrait. L'app recharge à chaque changement.
  func getTimeline(in context: Context, completion: @escaping (Timeline<RecipeTimersEntry>) -> Void) {
    completion(Timeline(entries: Self.entries(now: .now), policy: .never))
  }

  private static func entries(now: Date) -> [RecipeTimersEntry] {
    let file = RecipeTimersFile.shared
    let snapshot = file.read()
    let selected = file.selection()
    return ([now] + snapshot.changes(after: now)).map {
      RecipeTimersEntry(date: $0, timers: snapshot.visible(at: $0), selected: selected)
    }
  }

  private static var sample: RecipeTimersEntry {
    let timer = RecipeTimerSummary(
      id: UUID(), recipe: "Lasagnes aux poireaux", stepNumber: 4, step: "Enfourner 45 min",
      startedAt: .now.addingTimeInterval(-1_946), endsAt: .now.addingTimeInterval(754), destination: "")
    return RecipeTimersEntry(date: .now, timers: [timer], selected: nil)
  }
}

/// « Suivant » : exécuté dans l'extension, qui recharge ensuite le widget d'elle-même.
struct NextRecipeTimerIntent: AppIntent {
  static let title: LocalizedStringResource = "Minuteur suivant"
  static let isDiscoverable = false

  @Parameter(title: "Minuteur") var timerId: String

  init() {}
  init(_ id: UUID) { timerId = id.uuidString }

  func perform() async throws -> some IntentResult {
    if let id = UUID(uuidString: timerId) { RecipeTimersFile.shared.select(id) }
    return .result()
  }
}

private struct RecipeTimersWidgetView: View {
  let entry: RecipeTimersEntry
  @Environment(\.widgetFamily) private var family

  var body: some View {
    if entry.timers.isEmpty {
      EmptyTimersView(short: family == .systemSmall).widgetURL(RecipeTimersLink.menus.url)
    } else if family == .systemLarge {
      TimerListView(entry: entry)
    } else if let timer = entry.current {
      SingleTimerView(entry: entry, timer: timer, small: family == .systemSmall)
        .widgetURL(RecipeTimersLink.timer(timer.id).url)
    }
  }
}

private struct SingleTimerView: View {
  let entry: RecipeTimersEntry
  let timer: RecipeTimerSummary
  let small: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      VStack(alignment: .leading, spacing: 2) {
        RemainingText(timer: timer, date: entry.date)
          .font(.system(small ? .title : .largeTitle, design: .rounded).weight(.heavy))
        // Plat et étape cachés si l'iPhone masque les widgets une fois verrouillé, comme pour les courses.
        Text(timer.recipe).font(.subheadline.weight(.bold)).foregroundStyle(Kitchen.ink)
          .lineLimit(small && entry.next == nil ? 2 : 1)
          .privacySensitive()
        Text(small ? "Étape \(timer.stepNumber)" : "Étape \(timer.stepNumber) · \(timer.step)")
          .font(.footnote).foregroundStyle(Kitchen.inkMuted).lineLimit(1)
          .privacySensitive()
        if !small { TimerProgress(timer: timer, date: entry.date) }
      }
      .accessibilityElement(children: .combine)
      // Le minuteur suivant glisse à la place du précédent.
      .id(timer.id)
      .transition(.push(from: .trailing))
      Spacer(minLength: 0)
      if let next = entry.next {
        HStack {
          Text("\(entry.index + 1) sur \(entry.timers.count)").font(.caption).foregroundStyle(Kitchen.inkMuted)
          Spacer(minLength: 4)
          Button(intent: NextRecipeTimerIntent(next.id)) {
            Text("Suivant").font(.caption.weight(.semibold)).frame(minHeight: 30)
          }
          .buttonStyle(.bordered)
          .tint(Kitchen.accent)
          .accessibilityLabel("Minuteur suivant")
        }
      }
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
  }
}

private struct TimerListView: View {
  let entry: RecipeTimersEntry
  private static let limit = 4

  var body: some View {
    VStack(alignment: .leading, spacing: Space.s) {
      Text("Minuteurs en cours").font(.headline).foregroundStyle(Kitchen.ink)
      ForEach(entry.timers.prefix(Self.limit)) { timer in
        if let url = RecipeTimersLink.timer(timer.id).url {
          Link(destination: url) {
            VStack(alignment: .leading, spacing: 4) {
              HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 0) {
                  Text(timer.recipe).font(.subheadline.weight(.bold)).foregroundStyle(Kitchen.ink)
                  Text("Étape \(timer.stepNumber) · \(timer.step)").font(.footnote).foregroundStyle(Kitchen.inkMuted)
                }
                .lineLimit(1)
                .privacySensitive()
                .frame(maxWidth: .infinity, alignment: .leading)
                RemainingText(timer: timer, date: entry.date)
                  .font(.system(.title3, design: .rounded).weight(.heavy))
                  .multilineTextAlignment(.trailing)
                  .frame(maxWidth: 96, alignment: .trailing)
              }
              TimerProgress(timer: timer, date: entry.date)
            }
            .accessibilityElement(children: .combine)
          }
        }
      }
      let more = entry.timers.count - Self.limit
      if more > 0 {
        Text(more == 1 ? "et 1 autre" : "et \(more) autres").font(.footnote).foregroundStyle(Kitchen.inkMuted)
      }
      Spacer(minLength: 0)
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
  }
}

private struct RemainingText: View {
  let timer: RecipeTimerSummary
  let date: Date

  var body: some View {
    Group {
      if timer.isFinished(at: date) {
        Text("Terminé")
      } else {
        Text(timerInterval: date...timer.endsAt, countsDown: true).monospacedDigit()
      }
    }
    .foregroundStyle(Kitchen.accent)
    .lineLimit(1)
    .minimumScaleFactor(0.6)
  }
}

private struct TimerProgress: View {
  let timer: RecipeTimerSummary
  let date: Date

  var body: some View {
    Group {
      if timer.isFinished(at: date) {
        ProgressView(value: 1)
      } else {
        ProgressView(timerInterval: min(timer.startedAt, timer.endsAt)...timer.endsAt, countsDown: false) {
          EmptyView()
        } currentValueLabel: {
          EmptyView()
        }
      }
    }
    .tint(Kitchen.herb)
    .accessibilityHidden(true)
  }
}

private struct EmptyTimersView: View {
  let short: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      Text("Aucun minuteur").font(.headline).foregroundStyle(Kitchen.ink)
      Text(
        short
          ? "Cochez une étape avec une durée."
          : "Cochez une étape avec une durée, par exemple « Enfourner 45 min », pour en lancer un."
      )
      .font(.footnote).foregroundStyle(Kitchen.inkMuted)
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    .accessibilityElement(children: .combine)
  }
}
