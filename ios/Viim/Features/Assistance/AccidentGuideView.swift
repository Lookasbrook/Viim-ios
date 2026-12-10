import SwiftUI

/// Guide accident hors ligne : étapes courtes, sans collecte de données.
/// Ne remplace ni les secours ni un formulaire officiel.
struct AccidentGuideView: View {
    private struct Step: Identifiable {
        let id: Int
        let symbol: String
        let title: String
        let lines: [String]
    }

    private let steps: [Step] = [
        Step(id: 1, symbol: "exclamationmark.triangle.fill", title: "Protéger", lines: [
            "Arrêtez-vous sans gêner, allumez les feux de détresse.",
            "Éloignez-vous de la circulation ; à moto, gardez votre casque si vous êtes blessé.",
            "Coupez le moteur. Ne fumez pas près des véhicules."
        ]),
        Step(id: 2, symbol: "phone.fill", title: "Alerter", lines: [
            "En cas de blessé, appelez les secours avec les numéros de l'écran Assistance.",
            "Dites où vous êtes, combien de blessés, s'ils respirent et parlent.",
            "Restez joignable : ne raccrochez pas le premier."
        ]),
        Step(id: 3, symbol: "cross.fill", title: "Secourir", lines: [
            "Ne déplacez pas un blessé, sauf danger immédiat (feu, circulation).",
            "Ne retirez pas le casque d'un motocycliste blessé.",
            "Parlez-lui, couvrez-le, restez près de lui jusqu'à l'arrivée des secours."
        ]),
        Step(id: 4, symbol: "camera.fill", title: "Noter", lines: [
            "Prenez en photo les véhicules, les plaques et la position sur la route.",
            "Notez le nom, le téléphone et l'assurance de l'autre conducteur, et les témoins.",
            "Ces informations restent sur votre téléphone : Viim ne les collecte pas."
        ]),
        Step(id: 5, symbol: "doc.text.fill", title: "Déclarer", lines: [
            "Suivez la procédure officielle de votre pays (police, gendarmerie ou constat de votre assureur).",
            "Prévenez votre assureur rapidement, dans le délai prévu par votre contrat."
        ])
    ]

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "info.circle.fill")
                        .foregroundStyle(ViimColors.indigoPagne)
                    Text("Ce guide fonctionne sans Internet. Il ne remplace ni les secours ni un formulaire officiel.")
                        .font(.footnote)
                        .foregroundStyle(ViimColors.inkNight)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(ViimColors.indigoPagne.opacity(0.07))
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                ForEach(steps) { step in
                    ViimCard {
                        HStack(alignment: .top, spacing: 12) {
                            ZStack {
                                Circle().fill(ViimColors.laterite.opacity(0.14))
                                Text("\(step.id)")
                                    .font(.system(size: 17, weight: .heavy, design: .rounded))
                                    .foregroundStyle(ViimColors.laterite)
                            }
                            .frame(width: 38, height: 38)
                            VStack(alignment: .leading, spacing: 6) {
                                Label(step.title, systemImage: step.symbol)
                                    .font(.subheadline.weight(.bold))
                                ForEach(step.lines, id: \.self) { line in
                                    Text(line)
                                        .font(.footnote)
                                        .foregroundStyle(ViimColors.slateMuted)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }
                        }
                    }
                }

                Text("Gestes généraux de premiers secours (Protéger, Alerter, Secourir). La procédure de déclaration dépend de votre pays : en cas de doute, demandez à la police, à la gendarmerie ou à votre assureur.")
                    .font(.caption2)
                    .foregroundStyle(ViimColors.slateMuted)
                    .multilineTextAlignment(.center)
            }
            .padding(14)
        }
        .background(ViimColors.sandBackground.ignoresSafeArea())
        .navigationTitle("Guide accident")
        .navigationBarTitleDisplayMode(.inline)
    }
}
