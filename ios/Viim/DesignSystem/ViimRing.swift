import SwiftUI

/// Anneau Viim : piste en pointillés (la route latérite) et arc plein qui se
/// remplit une seule fois. `progress` nil = donnée indisponible (piste seule).
struct ViimRing<Center: View>: View {
    let progress: Double?
    let tint: Color
    var lineWidth: CGFloat = 9
    var animate: Bool = true
    @ViewBuilder let center: () -> Center
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var shown: Double = 0

    var body: some View {
        ZStack {
            Circle()
                .stroke(
                    ViimColors.borderWarm,
                    style: StrokeStyle(lineWidth: lineWidth * 0.45, lineCap: .round, dash: [2, 7])
                )
            if progress != nil {
                Circle()
                    .trim(from: 0, to: shown)
                    .stroke(tint, style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
                    .rotationEffect(.degrees(-90))
            }
            center()
        }
        .onAppear { update() }
        .onChange(of: progress) { _ in update() }
        .accessibilityElement(children: .combine)
    }

    private func update() {
        let target = min(max(progress ?? 0, 0), 1)
        guard animate, !reduceMotion else {
            shown = target
            return
        }
        withAnimation(.spring(response: 0.9, dampingFraction: 0.9).delay(0.1)) {
            shown = target
        }
    }
}

/// Pastille de repère d'un trajet (atteint / à travailler / indisponible).
struct TripMarkerDot: View {
    let state: TripMarkerState
    let symbol: String
    let label: String
    var size: CGFloat = 30

    var body: some View {
        VStack(spacing: 4) {
            Image(systemName: symbol)
                .font(.system(size: size * 0.42, weight: .bold))
                .foregroundStyle(foreground)
                .frame(width: size, height: size)
                .background(background)
                .clipShape(Circle())
                .overlay(
                    Circle().stroke(
                        state == .unavailable ? ViimColors.borderWarm : .clear,
                        style: StrokeStyle(lineWidth: 1.5, dash: [2, 3])
                    )
                )
            if !label.isEmpty {
                Text(label)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(ViimColors.slateMuted)
                    .lineLimit(1)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(label) : \(stateText)")
    }

    private var foreground: Color {
        switch state {
        case .reached: return .white
        case .notReached: return ViimColors.laterite
        case .unavailable: return ViimColors.slateMuted.opacity(0.6)
        }
    }

    private var background: Color {
        switch state {
        case .reached: return ViimColors.vertNere
        case .notReached: return ViimColors.laterite.opacity(0.14)
        case .unavailable: return ViimColors.sandBackground
        }
    }

    private var stateText: String {
        switch state {
        case .reached: return "repère atteint"
        case .notReached: return "à travailler"
        case .unavailable: return "indisponible"
        }
    }
}
