import SwiftUI

/// Pas à pas numéroté d'un agent. Chaque étape est lue d'un bloc.
struct AgentSteps: View {
  let steps: [AgentGuide.Step]

  var body: some View {
    Section("Pas à pas") {
      ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
          Text("\(index + 1)")
            .font(.subheadline.weight(.heavy))
            .foregroundStyle(Kitchen.onAccentContainer)
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(Kitchen.accentContainer, in: Capsule())
          VStack(alignment: .leading, spacing: 4) {
            Text(step.text).foregroundStyle(Kitchen.ink)
            if let note = step.note {
              Text(note).font(.subheadline).foregroundStyle(Kitchen.inkMuted)
            }
          }
          .fixedSize(horizontal: false, vertical: true)
          .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
          "Étape \(index + 1) sur \(steps.count) : \(step.text)" + (step.note.map { " \($0)" } ?? "")
        )
        .accessibilityIdentifier("agentsStep.\(index + 1)")
      }
    }
  }
}
