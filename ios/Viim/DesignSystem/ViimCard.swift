import SwiftUI
import UIKit

enum ViimMotion {
    static let microDuration: Double = 0.22
    static let entranceResponse: Double = 0.45
    static let entranceDamping: Double = 0.85
    static let staggerStep: Double = 0.04

    static func entranceAnimation(index: Int, reduceMotion: Bool) -> Animation? {
        guard !reduceMotion else { return nil }
        return .spring(response: entranceResponse, dampingFraction: entranceDamping)
            .delay(Double(index) * staggerStep)
    }
}

struct ViimCard<Content: View>: View {
    private let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        content
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .foregroundStyle(ViimColors.inkNight)
            .background(ViimColors.cardWarm)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(ViimColors.borderWarm, lineWidth: 1)
            )
    }
}

/// Apparition en cascade des cartes d'un ecran : respecte "Reduire les animations".
private struct StaggeredAppearModifier: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let visible: Bool
    let index: Int

    func body(content: Content) -> some View {
        content
            .opacity(visible ? 1 : (reduceMotion ? 1 : 0))
            .offset(y: visible ? 0 : (reduceMotion ? 0 : 12))
            .animation(ViimMotion.entranceAnimation(index: index, reduceMotion: reduceMotion), value: visible)
    }
}

extension View {
    func staggeredAppear(_ visible: Bool, index: Int) -> some View {
        modifier(StaggeredAppearModifier(visible: visible, index: index))
    }

    /// Les claviers numeriques et telephoniques iOS n'affichent pas de touche
    /// Retour. Ce bouton commun garantit que chaque formulaire Viim reste
    /// quittable, y compris sur les petits ecrans.
    func viimKeyboardDismissal() -> some View {
        self
            .scrollDismissesKeyboard(.interactively)
            .toolbar {
                ToolbarItemGroup(placement: .keyboard) {
                    Spacer()
                    Button("common.done") {
                        UIApplication.shared.sendAction(
                            #selector(UIResponder.resignFirstResponder),
                            to: nil,
                            from: nil,
                            for: nil
                        )
                    }
                }
            }
    }
}

/// Pastille d'etat qui pulse doucement : reservee aux etats reellement actifs
/// (trajet en cours, detection GPS), jamais aux etats statiques.
struct PulsingDot: View {
    let color: Color
    @State private var isPulsing = false

    var body: some View {
        ZStack {
            Circle()
                .fill(color.opacity(0.35))
                .frame(width: 14, height: 14)
                .scaleEffect(isPulsing ? 1.6 : 0.8)
                .opacity(isPulsing ? 0 : 0.9)
            Circle()
                .fill(color)
                .frame(width: 8, height: 8)
        }
        .onAppear {
            withAnimation(.easeOut(duration: 1.2).repeatForever(autoreverses: false)) {
                isPulsing = true
            }
        }
        .accessibilityHidden(true)
    }
}

struct ViimBrandMark: View {
    var body: some View {
        HStack(spacing: 0) {
            Text("Viim")
                .foregroundStyle(ViimColors.inkNight)
            Text(".")
                .foregroundStyle(ViimColors.laterite)
        }
        .font(.system(size: 20, weight: .heavy, design: .rounded))
        .accessibilityLabel("Viim")
    }
}

struct ViimChip: View {
    let titleKey: LocalizedStringKey
    let style: Style

    enum Style {
        case success
        case warning
        case danger
        case neutral

        var iconName: String {
            switch self {
            case .success: "checkmark.circle.fill"
            case .warning: "exclamationmark.triangle.fill"
            case .danger: "exclamationmark.octagon.fill"
            case .neutral: "info.circle.fill"
            }
        }

        var foreground: Color {
            switch self {
            case .success: ViimColors.vertNere
            case .warning: ViimColors.warningText
            case .danger: ViimColors.dangerRed
            case .neutral: ViimColors.indigoPagne
            }
        }

        var background: Color {
            switch self {
            case .success: Color(hex: 0xE2F3EC)
            case .warning: Color(hex: 0xFDEBD7)
            case .danger: Color(hex: 0xFBE5E5)
            case .neutral: Color(hex: 0xECEEF9)
            }
        }
    }

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: style.iconName)
                .font(.caption2.weight(.bold))
            Text(titleKey)
                .font(.caption2.weight(.bold))
        }
        .foregroundStyle(style.foreground)
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .background(style.background)
        .clipShape(Capsule())
        .lineLimit(1)
        .minimumScaleFactor(0.85)
    }
}

struct VehicleIllustration: View {
    let type: VehicleType
    var width: CGFloat = 150

    var body: some View {
        ZStack {
            Ellipse()
                .fill(Color(hex: 0xE1EAF2))
                .frame(width: width * 0.8, height: width * 0.05)
                .offset(y: width * 0.23)

            switch type {
            case .moto:
                motorcycle
            case .voiture:
                car
            case .velo:
                bicycle
            }
        }
        .frame(width: width, height: width * 0.56)
        .accessibilityHidden(true)
    }

    private var motorcycle: some View {
        GeometryReader { proxy in
            let w = proxy.size.width
            let h = proxy.size.height

            ZStack {
                Circle()
                    .stroke(ViimColors.navy, lineWidth: w * 0.035)
                    .frame(width: w * 0.22, height: w * 0.22)
                    .position(x: w * 0.24, y: h * 0.72)
                Circle()
                    .fill(ViimColors.navy)
                    .frame(width: w * 0.07, height: w * 0.07)
                    .position(x: w * 0.24, y: h * 0.72)
                Circle()
                    .stroke(ViimColors.navy, lineWidth: w * 0.035)
                    .frame(width: w * 0.22, height: w * 0.22)
                    .position(x: w * 0.76, y: h * 0.72)
                Circle()
                    .fill(ViimColors.navy)
                    .frame(width: w * 0.07, height: w * 0.07)
                    .position(x: w * 0.76, y: h * 0.72)

                Path { path in
                    path.move(to: CGPoint(x: w * 0.24, y: h * 0.72))
                    path.addLine(to: CGPoint(x: w * 0.41, y: h * 0.72))
                    path.addLine(to: CGPoint(x: w * 0.50, y: h * 0.45))
                    path.addLine(to: CGPoint(x: w * 0.64, y: h * 0.45))
                    path.addLine(to: CGPoint(x: w * 0.76, y: h * 0.72))
                }
                .stroke(ViimColors.blue, style: StrokeStyle(lineWidth: w * 0.04, lineCap: .round, lineJoin: .round))

                Path { path in
                    path.move(to: CGPoint(x: w * 0.64, y: h * 0.45))
                    path.addLine(to: CGPoint(x: w * 0.70, y: h * 0.25))
                    path.addLine(to: CGPoint(x: w * 0.76, y: h * 0.25))
                }
                .stroke(ViimColors.blue, style: StrokeStyle(lineWidth: w * 0.035, lineCap: .round, lineJoin: .round))

                RoundedRectangle(cornerRadius: 5)
                    .fill(ViimColors.navy)
                    .frame(width: w * 0.18, height: h * 0.11)
                    .position(x: w * 0.53, y: h * 0.34)
                RoundedRectangle(cornerRadius: 6)
                    .fill(ViimColors.gold)
                    .frame(width: w * 0.14, height: h * 0.13)
                    .position(x: w * 0.38, y: h * 0.58)
            }
        }
    }

    private var car: some View {
        GeometryReader { proxy in
            let w = proxy.size.width
            let h = proxy.size.height

            ZStack {
                RoundedRectangle(cornerRadius: w * 0.08)
                    .fill(ViimColors.blue)
                    .frame(width: w * 0.72, height: h * 0.30)
                    .position(x: w * 0.50, y: h * 0.60)
                Path { path in
                    path.move(to: CGPoint(x: w * 0.30, y: h * 0.56))
                    path.addLine(to: CGPoint(x: w * 0.40, y: h * 0.35))
                    path.addLine(to: CGPoint(x: w * 0.62, y: h * 0.35))
                    path.addLine(to: CGPoint(x: w * 0.72, y: h * 0.56))
                }
                .fill(ViimColors.navy)
                RoundedRectangle(cornerRadius: 5)
                    .fill(Color.white.opacity(0.85))
                    .frame(width: w * 0.15, height: h * 0.12)
                    .position(x: w * 0.45, y: h * 0.45)
                RoundedRectangle(cornerRadius: 5)
                    .fill(Color.white.opacity(0.85))
                    .frame(width: w * 0.15, height: h * 0.12)
                    .position(x: w * 0.60, y: h * 0.45)
                Circle()
                    .fill(ViimColors.navy)
                    .frame(width: w * 0.14, height: w * 0.14)
                    .position(x: w * 0.32, y: h * 0.74)
                Circle()
                    .fill(ViimColors.navy)
                    .frame(width: w * 0.14, height: w * 0.14)
                    .position(x: w * 0.70, y: h * 0.74)
            }
        }
    }

    private var bicycle: some View {
        GeometryReader { proxy in
            let w = proxy.size.width
            let h = proxy.size.height

            ZStack {
                Circle()
                    .stroke(ViimColors.green, lineWidth: w * 0.035)
                    .frame(width: w * 0.24, height: w * 0.24)
                    .position(x: w * 0.25, y: h * 0.72)
                Circle()
                    .stroke(ViimColors.green, lineWidth: w * 0.035)
                    .frame(width: w * 0.24, height: w * 0.24)
                    .position(x: w * 0.75, y: h * 0.72)
                Path { path in
                    path.move(to: CGPoint(x: w * 0.25, y: h * 0.72))
                    path.addLine(to: CGPoint(x: w * 0.45, y: h * 0.48))
                    path.addLine(to: CGPoint(x: w * 0.57, y: h * 0.72))
                    path.addLine(to: CGPoint(x: w * 0.25, y: h * 0.72))
                    path.move(to: CGPoint(x: w * 0.45, y: h * 0.48))
                    path.addLine(to: CGPoint(x: w * 0.75, y: h * 0.72))
                    path.move(to: CGPoint(x: w * 0.57, y: h * 0.72))
                    path.addLine(to: CGPoint(x: w * 0.70, y: h * 0.42))
                    path.addLine(to: CGPoint(x: w * 0.78, y: h * 0.42))
                }
                .stroke(ViimColors.navy, style: StrokeStyle(lineWidth: w * 0.035, lineCap: .round, lineJoin: .round))
            }
        }
    }
}

struct MetricGrid: View {
    let metrics: [Metric]

    struct Metric: Identifiable {
        let id = UUID()
        let valueKey: LocalizedStringKey
        let labelKey: LocalizedStringKey
        var color: Color = ViimColors.text
        var isLarge = false
    }

    var body: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 10) {
            ForEach(metrics) { metric in
                VStack(spacing: 2) {
                    Text(metric.valueKey)
                        .font((metric.isLarge ? Font.system(size: 34, weight: .heavy) : Font.system(size: 17, weight: .bold)).monospacedDigit())
                        .foregroundStyle(metric.color)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                    Text(metric.labelKey)
                        .font(.caption2)
                        .foregroundStyle(ViimColors.muted)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                .frame(maxWidth: .infinity)
            }
        }
    }
}

struct StatusRow: View {
    let titleKey: LocalizedStringKey
    let detailKey: LocalizedStringKey
    let systemImage: String
    let tint: Color

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.headline)
                .foregroundStyle(tint)
                .frame(width: 28)

            VStack(alignment: .leading, spacing: 2) {
                Text(titleKey)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(ViimColors.text)
                Text(detailKey)
                    .font(.caption)
                    .foregroundStyle(ViimColors.muted)
            }

            Spacer(minLength: 0)
        }
    }
}

// MARK: - Composants « Harmattan » (Soleil, Tendance, Tuiles, Bons plans)

struct SunriseHorizon: View {
    let vehicleType: VehicleType
    var animate: Bool = true
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var roadProgress: CGFloat = 0

    var body: some View {
        GeometryReader { proxy in
            let w = proxy.size.width
            let h = proxy.size.height
            let progress: CGFloat = (reduceMotion || !animate) ? 1 : roadProgress

            ZStack {
                Circle()
                    .fill(
                        RadialGradient(
                            colors: [ViimColors.soleilFaso.opacity(0.95), ViimColors.laterite.opacity(0.85)],
                            center: .center,
                            startRadius: 2,
                            endRadius: 34
                        )
                    )
                    .frame(width: 44, height: 44)
                    .offset(y: (1 - progress) * 18)
                    .position(x: w * 0.78, y: h * 0.42)

                Path { path in
                    path.move(to: CGPoint(x: 0, y: h * 0.72))
                    path.addQuadCurve(
                        to: CGPoint(x: w, y: h * 0.72),
                        control: CGPoint(x: w * 0.5, y: h * 0.65)
                    )
                }
                .stroke(Color.white.opacity(0.28), lineWidth: 1.5)

                Path { path in
                    path.move(to: CGPoint(x: w * 0.08, y: h * 0.86))
                    path.addCurve(
                        to: CGPoint(x: w * 0.92, y: h * 0.72),
                        control1: CGPoint(x: w * 0.35, y: h * 0.72),
                        control2: CGPoint(x: w * 0.65, y: h * 0.86)
                    )
                }
                .trim(from: 0, to: progress)
                .stroke(
                    ViimColors.soleilFaso,
                    style: StrokeStyle(lineWidth: 3.5, lineCap: .round, dash: [8, 6])
                )

                Image(systemName: vehicleIconName)
                    .font(.system(size: 18, weight: .bold))
                    .foregroundStyle(.white)
                    .padding(7)
                    .background(ViimColors.laterite)
                    .clipShape(Circle())
                    .position(
                        x: w * (0.08 + 0.80 * progress),
                        y: h * (0.86 - 0.14 * progress)
                    )
                    .opacity(progress > 0.05 ? 1 : 0)
            }
            .onAppear {
                if reduceMotion || !animate {
                    roadProgress = 1
                } else {
                    withAnimation(.easeOut(duration: 0.65)) {
                        roadProgress = 1
                    }
                }
            }
        }
        .accessibilityHidden(true)
    }

    private var vehicleIconName: String {
        switch vehicleType {
        case .moto: "motorcycle.fill"
        case .voiture: "car.fill"
        case .velo: "bicycle"
        }
    }
}

struct SunScoreGauge: View {
    let score: Int?
    let statusLabel: String
    let accentColor: Color
    var animate: Bool = true
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var filledRatio: CGFloat = 0

    private var targetRatio: CGFloat {
        guard let score else { return 0 }
        return CGFloat(min(max(Double(score) / 100.0, 0), 1))
    }

    var body: some View {
        let ratio = (reduceMotion || !animate) ? targetRatio : filledRatio
        VStack(spacing: 4) {
            ZStack(alignment: .bottom) {
                Circle()
                    .trim(from: 0.5, to: 1.0)
                    .stroke(Color.white.opacity(0.24), style: StrokeStyle(lineWidth: 10, lineCap: .round))
                    .frame(width: 112, height: 112)

                Circle()
                    .trim(from: 0.5, to: 0.5 + 0.5 * ratio)
                    .stroke(ViimColors.soleilFaso, style: StrokeStyle(lineWidth: 10, lineCap: .round))
                    .frame(width: 112, height: 112)

                VStack(spacing: 1) {
                    Text(score.map(String.init) ?? "—")
                        .font(.system(size: 30, weight: .heavy, design: .rounded).monospacedDigit())
                        .foregroundStyle(.white)
                        .contentTransition(.numericText())
                    Text("/100")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(.white.opacity(0.88))
                }
                .padding(.bottom, 6)
            }
            .frame(width: 120, height: 70)

            Text(statusLabel)
                .font(.footnote.weight(.bold))
                .foregroundStyle(.white)
                .padding(.horizontal, 10)
                .padding(.vertical, 3)
                .background(accentColor.opacity(0.92))
                .clipShape(Capsule())
        }
        .onAppear {
            if reduceMotion || !animate {
                filledRatio = targetRatio
            } else {
                withAnimation(.spring(response: 0.65, dampingFraction: 0.85)) {
                    filledRatio = targetRatio
                }
            }
        }
        .onChange(of: score) { _ in
            if reduceMotion {
                filledRatio = targetRatio
            } else {
                withAnimation(.spring(response: 0.45, dampingFraction: 0.85)) {
                    filledRatio = targetRatio
                }
            }
        }
    }
}

struct TrendChip: View {
    let delta: Int
    let label: String
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var bounced = false

    private var isPositive: Bool { delta >= 0 }

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: isPositive ? "arrowtriangle.up.fill" : "arrowtriangle.down.fill")
                .font(.caption2.weight(.bold))
                .offset(y: (bounced || reduceMotion) ? 0 : (isPositive ? 3 : -3))
            Text("\(delta >= 0 ? "+" : "")\(delta) \(label)")
                .font(.footnote.weight(.bold))
        }
        .foregroundStyle(isPositive ? ViimColors.vertNere : ViimColors.warningText)
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(Color.white.opacity(0.95))
        .clipShape(Capsule())
        .onAppear {
            guard !reduceMotion else { return }
            withAnimation(.spring(response: 0.35, dampingFraction: 0.55).delay(0.15)) {
                bounced = true
            }
        }
    }
}

struct StatTile: View {
    let value: String
    let label: String
    var valueColor: Color = ViimColors.inkNight

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value)
                .font(.system(size: 22, weight: .heavy, design: .rounded).monospacedDigit())
                .foregroundStyle(valueColor)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .contentTransition(.numericText())
            Text(label)
                .font(.footnote.weight(.medium))
                .foregroundStyle(ViimColors.slateMuted)
                .lineLimit(2)
                .minimumScaleFactor(0.85)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(ViimColors.cardWarm)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(ViimColors.borderWarm, lineWidth: 1)
        )
    }
}

/// Carte « Bons plans · Sponsorisé » volontairement statique (0 animation),
/// sans couleur d'alerte ni de statut, toujours clairement identifiée et
/// masquable 30 jours en un geste.
struct SponsoredSlotCard: View {
    let offer: SponsoredOffer
    let onHide30Days: () -> Void
    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Sponsorisé · \(offer.partner)")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(ViimColors.slateMuted)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Color.white.opacity(0.8))
                    .clipShape(Capsule())
                Spacer()
                Button("Masquer 30 j") {
                    onHide30Days()
                }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(ViimColors.slateMuted)
            }

            Text(offer.title)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(ViimColors.inkNight)

            Text(offer.body)
                .font(.footnote)
                .foregroundStyle(ViimColors.slateMuted)
                .fixedSize(horizontal: false, vertical: true)

            if let rawURL = offer.ctaUrl,
               let url = URL(string: rawURL),
               ["https", "tel"].contains(url.scheme?.lowercased() ?? "") {
                Button {
                    openURL(url)
                } label: {
                    HStack(spacing: 6) {
                        Text(offer.ctaLabel ?? "En savoir plus")
                        Image(systemName: "arrow.up.right")
                    }
                    .font(.footnote.weight(.bold))
                    .foregroundStyle(ViimColors.indigoPagne)
                }
                .padding(.top, 2)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(ViimColors.sponsoredSand)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(style: StrokeStyle(lineWidth: 1, dash: [5, 4]))
                .foregroundStyle(ViimColors.slateMuted.opacity(0.45))
        )
    }
}

struct AnimatedProgressBar: View {
    let progress: CGFloat
    let color: Color
    var animate = true

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(Color(hex: 0xECE5DA))
                Capsule()
                    .fill(
                        LinearGradient(
                            colors: [color.opacity(0.78), color],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                    )
                    .frame(width: animate ? max(8, proxy.size.width * min(max(progress, 0), 1)) : 8)
            }
        }
        .frame(height: 8)
    }
}

struct PressableButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.97 : 1)
            .opacity(configuration.isPressed ? 0.92 : 1)
            .animation(.spring(response: 0.25, dampingFraction: 0.72), value: configuration.isPressed)
    }
}

/// Ligne d'action secondaire unique dans toute l'app : fond indigo léger,
/// rayon 12, hauteur minimale 48, chevron. Remplace les boutons pleins,
/// lavande ou contour qui variaient d'un écran à l'autre.
struct ViimLinkRow: View {
    let icon: String
    let title: String
    var tint: Color = ViimColors.indigoPagne
    var detail: String? = nil

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(tint)
                .frame(width: 22)
            Text(title)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(ViimColors.inkNight)
            Spacer(minLength: 8)
            if let detail {
                Text(detail)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(ViimColors.slateMuted)
            }
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.bold))
                .foregroundStyle(ViimColors.slateMuted)
        }
        .padding(.horizontal, 14)
        .frame(minHeight: 48)
        .background(tint.opacity(0.07), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .contentShape(Rectangle())
    }
}

extension View {
    /// Écran poussé (détail) : fond sable, barre de navigation opaque pour que
    /// le contenu ne passe pas sous le titre, et barre d'onglets masquée.
    func viimPushedScreen() -> some View {
        self
            .background(ViimColors.sandBackground.ignoresSafeArea())
            .toolbar(.visible, for: .navigationBar)
            .toolbarBackground(ViimColors.sandBackground, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbar(.hidden, for: .tabBar)
    }
}
