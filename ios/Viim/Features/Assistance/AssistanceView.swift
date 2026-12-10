import CoreLocation
import MapKit
import SwiftUI
import UIKit

@MainActor
final class CollisionCalibrationReviewStore: ObservableObject {
    enum ReviewError: Error, Equatable {
        case candidateMissing
        case reportUnavailable
    }

    @Published private(set) var pendingCandidates: [CollisionShadowCandidate] = []
    @Published private(set) var isUnavailable = false
    @Published private(set) var coverageSummary: CollisionShadowCoverageSummary?
    @Published private(set) var calibrationReport: CollisionShadowCalibrationReportEnvelope?
    @Published private(set) var isCoverageUnavailable = false

    private let candidateJournal: CollisionShadowJournal
    private let reviewJournal: CollisionShadowReviewJournal
    private let coverageJournal: CollisionShadowCoverageJournal
    private var finalizedTrips: [CollisionShadowFinalizedTripEvidence] = []

    init(
        candidateJournal: CollisionShadowJournal = CollisionShadowJournal(),
        reviewJournal: CollisionShadowReviewJournal = CollisionShadowReviewJournal(),
        coverageJournal: CollisionShadowCoverageJournal = CollisionShadowCoverageJournal()
    ) {
        self.candidateJournal = candidateJournal
        self.reviewJournal = reviewJournal
        self.coverageJournal = coverageJournal
    }

    func reload(trips: [TripRecord]? = nil) {
        if let trips {
            finalizedTrips = trips.compactMap(Self.finalizedTripEvidence)
        }
        var loadedCandidates: [CollisionShadowCandidate] = []
        var loadedAnnotations: [CollisionShadowReviewAnnotation] = []
        var candidateEvidenceAvailable = false
        do {
            let candidates = try candidateJournal.load()
            let annotations = try reviewJournal.load()
            loadedCandidates = candidates
            loadedAnnotations = annotations
            candidateEvidenceAvailable = true
            pendingCandidates = Self.pending(
                candidates: candidates,
                annotations: annotations
            )
            isUnavailable = false
        } catch {
            pendingCandidates = []
            isUnavailable = true
            let nsError = error as NSError
            ViimDiagnostics.log(
                "collision.shadow.review.load failed=true errorDomain=\(nsError.domain) errorCode=\(nsError.code)"
            )
        }

        do {
            let currentAlgorithmRecords = try coverageJournal.load().filter {
                $0.algorithmVersion == CollisionDetectionEngine.algorithmVersion
            }
            let summary = CollisionShadowCoverageSummary.summarize(
                currentAlgorithmRecords,
                finalizedTrips: finalizedTrips,
                candidates: loadedCandidates,
                annotations: loadedAnnotations,
                candidateEvidenceAvailable: candidateEvidenceAvailable
            )
            coverageSummary = summary
            calibrationReport = try CollisionShadowCalibrationReportEnvelope.make(
                summary: summary,
                algorithmVersion: CollisionDetectionEngine.algorithmVersion
            )
            isCoverageUnavailable = false
        } catch {
            coverageSummary = nil
            calibrationReport = nil
            isCoverageUnavailable = true
            let nsError = error as NSError
            ViimDiagnostics.log(
                "collision.shadow.coverage.load failed=true errorDomain=\(nsError.domain) errorCode=\(nsError.code)"
            )
        }
    }

    func createCalibrationReportExport() throws -> URL {
        guard let calibrationReport else { throw ReviewError.reportUnavailable }
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("ViimCollisionCalibration", isDirectory: true)
        try FileManager.default.createDirectory(
            at: directory,
            withIntermediateDirectories: true
        )
        let fileURL = directory.appendingPathComponent(
            "Viim-Collision-Calibration-v1.json"
        )
        try calibrationReport.encodedData().write(to: fileURL, options: .atomic)
        try FileManager.default.setAttributes(
            [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
            ofItemAtPath: fileURL.path
        )
        ViimDiagnostics.log(
            "collision.shadow.report.export created=true integrityValid=\(calibrationReport.hasValidIntegrity)"
        )
        return fileURL
    }

    func review(
        candidateID: UUID,
        label: CollisionShadowReviewLabel,
        reviewedAt: Date = Date()
    ) throws {
        let knownCandidateIDs = Set(try candidateJournal.load().map(\.id))
        guard knownCandidateIDs.contains(candidateID) else {
            throw ReviewError.candidateMissing
        }
        try reviewJournal.setReview(
            candidateID: candidateID,
            label: label,
            reviewedAt: reviewedAt
        )
        reload()
    }

    static func pending(
        candidates: [CollisionShadowCandidate],
        annotations: [CollisionShadowReviewAnnotation]
    ) -> [CollisionShadowCandidate] {
        let reviewedIDs = Set(annotations.map(\.candidateID))
        return candidates
            .filter { !reviewedIDs.contains($0.id) }
            .sorted { $0.impactAt > $1.impactAt }
    }

    private static func finalizedTripEvidence(
        _ trip: TripRecord
    ) -> CollisionShadowFinalizedTripEvidence? {
        guard trip.isTrustedForDisplay,
              trip.vehicleType != .velo,
              trip.durationSec > 0,
              trip.distanceKm.isFinite,
              trip.distanceKm > 0,
              trip.endDate >= trip.startDate else { return nil }
        return CollisionShadowFinalizedTripEvidence(
            id: trip.id,
            startDate: trip.startDate,
            endDate: trip.endDate,
            drivingDuration: TimeInterval(trip.durationSec),
            distanceKm: trip.distanceKm,
            vehicleType: trip.vehicleType
        )
    }
}

struct AssistanceView: View {
    @EnvironmentObject private var onboardingStore: OnboardingStore
    @EnvironmentObject private var locationService: LocationService
    @EnvironmentObject private var collisionCalibrationReviewStore: CollisionCalibrationReviewStore
    @EnvironmentObject private var protectionReadinessService: ProtectionReadinessService
    @State private var emergencyContacts: [EmergencyContact] = []
    @State private var medicalProfile: MedicalProfile?
    @State private var isSendingTest = false
    /// Attestation : les contacts ont accepté les messages WhatsApp de Viim (exigée avant tout envoi).
    @AppStorage("viim.contactsConsent") private var contactsConsent = false
    @State private var alertMessage: AssistanceAlertMessage?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    // Un seul titre (celui de la barre) : plus de bandeau qui le répète.
                    Text("Vos actions rapides en cas d'incident.")
                        .font(.subheadline)
                        .foregroundStyle(ViimColors.slateMuted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 2)

                    SectionHeader(titleKey: "assistance.emergency.section")

                    if detectedEmergencyCountry == .canada {
                        EmergencyButton(
                            titleKey: "assistance.emergency.call911",
                            phoneNumber: emergencyNumbers.firefighters,
                            tint: ViimColors.red
                        )
                    } else if detectedEmergencyCountry == .burkinaFaso {
                        HStack(spacing: 8) {
                            EmergencyButton(
                                titleKey: "assistance.firefighters.title",
                                phoneNumber: emergencyNumbers.firefighters,
                                tint: ViimColors.red
                            )
                            EmergencyButton(
                                titleKey: "assistance.police.title",
                                phoneNumber: emergencyNumbers.police,
                                tint: ViimColors.navy
                            )
                            EmergencyButton(
                                titleKey: "assistance.samu.title",
                                // SAMU Burkina : 15 (ministère de la Santé, Ouagadougou et Bobo-Dioulasso).
                                phoneNumber: "15",
                                tint: ViimColors.green
                            )
                        }
                    } else {
                        HStack(spacing: 10) {
                            EmergencyButton(
                                titleKey: "assistance.firefighters.title",
                                phoneNumber: emergencyNumbers.firefighters,
                                tint: ViimColors.red
                            )
                            EmergencyButton(
                                titleKey: "assistance.police.title",
                                phoneNumber: emergencyNumbers.police,
                                tint: ViimColors.navy
                            )
                        }
                    }

                    ViimCard {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack {
                                Label("assistance.manualAlerts.title", systemImage: "paperplane.fill")
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundStyle(ViimColors.text)
                                Spacer()
                                ViimChip(titleKey: emergencyContactStatusKey, style: emergencyContactStatusStyle)
                            }
                            Text("assistance.manualAlerts.detail")
                                .font(.caption)
                                .foregroundStyle(ViimColors.muted)
                                .fixedSize(horizontal: false, vertical: true)

                            Toggle(isOn: $contactsConsent) {
                                Text("assistance.consent.label")
                                    .font(.caption)
                                    .foregroundStyle(ViimColors.text)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            .tint(ViimColors.navy)
                            .disabled(emergencyContacts.isEmpty)
                            .accessibilityIdentifier("assistance.consent.toggle")

                            Button {
                                sendTestWhatsApp()
                            } label: {
                                Label(isSendingTest ? "assistance.test.sending" : "assistance.test.action", systemImage: "paperplane.fill")
                                    .font(.caption.weight(.bold))
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 40)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(ViimColors.indigoPagne)
                            .disabled(!canUseManualAlerts || isSendingTest)
                        }
                    }

                    // Contrat produit : la détection automatique reste indisponible et le dit.
                    ViimCard {
                        VStack(alignment: .leading, spacing: 8) {
                            Label("assistance.collisionCalibration.title", systemImage: "car.side.rear.and.collision.and.car.side.front")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(ViimColors.text)
                            ViimChip(titleKey: automaticCollisionStatusKey, style: automaticCollisionStatusStyle)
                            Text("assistance.collisionCalibration.detail")
                                .font(.caption)
                                .foregroundStyle(ViimColors.muted)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }

                    ViimCard {
                        VStack(spacing: 0) {
                            NavigationLink {
                                AccidentGuideView()
                            } label: {
                                AssistanceListRow(icon: "list.number", titleKey: "Guide accident", detailKey: "Hors ligne", tint: ViimColors.laterite)
                            }
                            .buttonStyle(.plain)

                            NavigationLink {
                                AssistanceLocationView()
                            } label: {
                                AssistanceListRow(icon: "location.fill", titleKey: "assistance.location.title", detailKey: "assistance.row.open", tint: ViimColors.blue)
                            }
                            .buttonStyle(.plain)

                            NavigationLink {
                                EmergencyContactsView(onChange: reloadSecureData)
                            } label: {
                                AssistanceListRow(icon: "person.2.fill", titleKey: "assistance.contacts.title", detailKey: emergencyContactDetailKey, tint: ViimColors.navy)
                            }
                            .buttonStyle(.plain)

                            NavigationLink {
                                MedicalProfileView(onChange: reloadSecureData)
                            } label: {
                                AssistanceListRow(icon: "cross.case.fill", titleKey: "assistance.medical.title", detailKey: medicalProfile?.hasContent == true ? "assistance.medical.savedStatus" : "assistance.medical.status", tint: ViimColors.green, showsDivider: false)
                            }
                            .buttonStyle(.plain)

                        }
                    }

                    Text("assistance.medical.privacy")
                        .font(.caption)
                        .foregroundStyle(ViimColors.muted)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 8)

                    Text("assistance.footer.publisher")
                        .font(.caption2)
                        .foregroundStyle(Color(hex: 0xA9B8C6))
                        .multilineTextAlignment(.center)
                        .padding(.top, 4)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
            }
            .background(ViimColors.background.ignoresSafeArea())
            .navigationTitle("assistance.title")
            .task {
                reloadSecureData()
            }
            .alert(item: $alertMessage) { message in
                Alert(
                    title: Text(message.titleKey),
                    message: Text(message.detailKey),
                    dismissButton: .default(Text("common.ok"))
                )
            }
        }
    }

    private func reloadSecureData() {
        do {
            let storedContacts = try SecureEmergencyContactStore.shared.loadAll()
            emergencyContacts = storedContacts.compactMap(BurkinaPhoneNumber.normalizedContact)
            protectionReadinessService.updateEmergencyContacts(storedContacts)
        } catch {
            emergencyContacts = []
            protectionReadinessService.markEmergencyContactsUnavailable()
            ViimDiagnostics.log("protection.contacts.load failed=true")
        }
        medicalProfile = try? SecureMedicalProfileStore.shared.load()
        collisionCalibrationReviewStore.reload()
    }

    private var detectedEmergencyCountry: SupportedCountry {
        switch PreventionRegion.classifyForAmbientServices(location: locationService.latestLocation) {
        case .burkina: return .burkinaFaso
        case .canada: return .canada
        case .outsideKnownRegions, .unknown:
            return onboardingStore.profile?.country ?? .other
        }
    }

    private var emergencyNumbers: EmergencyNumbers {
        EmergencyNumberCatalog.numbers(for: detectedEmergencyCountry)
    }

    private var emergencyContactStatusKey: LocalizedStringKey {
        switch protectionReadinessService.snapshot.manualAlerts {
        case .unavailable:
            return "assistance.contacts.unavailable"
        case .notConfigured:
            return "assistance.contacts.status"
        case .needsCorrection:
            return "assistance.contacts.needsCorrection"
        case .configuredUnverified:
            return "assistance.contacts.configuredUnverified"
        }
    }

    private var collectionHealthStatus: HomeStatusPresentation {
        HomeStatusPresenter.collectionHealth(
            protectionReadinessService.snapshot.collectionHealth.state
        )
    }

    private var collectionHealthSummary: CollectionHealthWindowSummary {
        protectionReadinessService.snapshot.collectionHealth.summary
    }

    private var collectionHealthChipStyle: ViimChip.Style {
        switch collectionHealthStatus.tone {
        case .success: return .success
        case .warning: return .warning
        case .danger: return .danger
        case .blue: return .neutral
        }
    }

    private var emergencyContactDetailKey: LocalizedStringKey {
        switch protectionReadinessService.snapshot.manualAlerts {
        case .unavailable:
            return "assistance.contacts.unavailable"
        case .needsCorrection:
            return "assistance.contacts.needsCorrection"
        case .notConfigured:
            return "assistance.contacts.status"
        case .configuredUnverified:
            return "assistance.contacts.configuredCount \(emergencyContacts.count)"
        }
    }

    private var emergencyContactStatusStyle: ViimChip.Style {
        switch protectionReadinessService.snapshot.manualAlerts {
        case .unavailable:
            return .danger
        case .notConfigured:
            return .neutral
        case .needsCorrection:
            return .danger
        case .configuredUnverified:
            return .warning
        }
    }

    private var automaticCollisionStatusKey: LocalizedStringKey {
        switch protectionReadinessService.snapshot.automaticCollision {
        case .unavailable:
            return "assistance.collisionCalibration.noAlerts"
        }
    }

    private var automaticCollisionStatusStyle: ViimChip.Style {
        switch protectionReadinessService.snapshot.automaticCollision {
        case .unavailable:
            return .warning
        }
    }

    private func sendTestWhatsApp() {
        guard canUseManualAlerts else {
            alertMessage = AssistanceAlertMessage(
                titleKey: "assistance.error.title",
                detailKey: manualAlertsBlockingDetailKey
            )
            return
        }

        isSendingTest = true
        let consent = contactsConsent
        let contacts = emergencyContacts
        let driverName = onboardingStore.profile?.firstName
        Task { @MainActor in
            defer { isSendingTest = false }
            var firstError: Error?
            var sentCount = 0
            for contact in contacts {
                do {
                    try await BackendAPIClient.shared.sendAlertTest(
                        contact: contact,
                        driverName: driverName,
                        contactsConsent: consent
                    )
                    sentCount += 1
                } catch {
                    if firstError == nil {
                        firstError = error
                    }
                }
            }

            if sentCount == contacts.count {
                alertMessage = AssistanceAlertMessage(titleKey: "assistance.test.success.title", detailKey: "assistance.test.success.detail")
            } else if sentCount > 0 {
                alertMessage = AssistanceAlertMessage(
                    titleKey: "assistance.send.partial.title",
                    detailKey: "assistance.send.partial.detail"
                )
            } else if let firstError {
                alertMessage = AssistanceAlertMessage(titleKey: "assistance.error.title", detailKey: AssistanceAPIErrorPresenter.detailKey(for: firstError, fallbackKey: "assistance.test.error"))
            }
        }
    }

    private var canUseManualAlerts: Bool {
        guard protectionReadinessService.snapshot.network == .online else {
            return false
        }
        if case .configuredUnverified = protectionReadinessService.snapshot.manualAlerts {
            return !emergencyContacts.isEmpty && contactsConsent
        }
        return false
    }

    private var manualAlertsBlockingDetailKey: LocalizedStringKey {
        if protectionReadinessService.snapshot.network == .offline {
            return "assistance.error.offline"
        }
        switch protectionReadinessService.snapshot.manualAlerts {
        case .unavailable:
            return "assistance.contacts.unavailable"
        case .needsCorrection:
            return "assistance.contacts.correctRequired"
        case .configuredUnverified where !emergencyContacts.isEmpty && !contactsConsent:
            return "assistance.error.consentRequired"
        case .notConfigured, .configuredUnverified:
            return "assistance.test.missingContact"
        }
    }
}

private struct CollisionCalibrationReviewView: View {
    @EnvironmentObject private var store: CollisionCalibrationReviewStore
    @EnvironmentObject private var tripManager: TripManager
    @State private var alertMessage: AssistanceAlertMessage?
    @State private var reportExport: CollisionCalibrationReportExport?

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                ViimCard {
                    Label {
                        Text("assistance.collisionCalibration.disclaimer")
                            .font(.caption.weight(.semibold))
                            .fixedSize(horizontal: false, vertical: true)
                    } icon: {
                        Image(systemName: "exclamationmark.triangle.fill")
                    }
                    .foregroundStyle(ViimColors.warningText)
                }

                CollisionCalibrationCoverageCard(
                    summary: store.coverageSummary,
                    report: store.calibrationReport,
                    isUnavailable: store.isCoverageUnavailable
                )

                if store.calibrationReport != nil {
                    Button {
                        exportCalibrationReport()
                    } label: {
                        Label(
                            "assistance.collisionCalibration.report.export",
                            systemImage: "square.and.arrow.up"
                        )
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .tint(ViimColors.blue)
                }

                if store.isUnavailable {
                    AssistanceDetailView(
                        icon: "externaldrive.badge.exclamationmark",
                        titleKey: "assistance.collisionCalibration.unavailable.title",
                        detailKey: "assistance.collisionCalibration.unavailable.detail",
                        tint: ViimColors.warning
                    )
                    .frame(minHeight: 260)
                } else if store.pendingCandidates.isEmpty {
                    AssistanceDetailView(
                        icon: "checkmark.circle",
                        titleKey: "assistance.collisionCalibration.empty.title",
                        detailKey: "assistance.collisionCalibration.empty.detail",
                        tint: ViimColors.blue
                    )
                    .frame(minHeight: 260)
                } else {
                    ForEach(store.pendingCandidates) { candidate in
                        CollisionCalibrationCandidateCard(candidate: candidate) { label in
                            do {
                                try store.review(candidateID: candidate.id, label: label)
                            } catch {
                                alertMessage = AssistanceAlertMessage(
                                    titleKey: "assistance.error.title",
                                    detailKey: "assistance.collisionCalibration.reviewError"
                                )
                            }
                        }
                    }
                }
            }
            .padding(14)
        }
        .background(ViimColors.background.ignoresSafeArea())
        .navigationTitle("assistance.collisionCalibration.reviewTitle")
        .task { store.reload(trips: tripManager.recentTrips) }
        .sheet(item: $reportExport) { export in
            CollisionCalibrationShareSheet(activityItems: [export.fileURL])
        }
        .alert(item: $alertMessage) { message in
            Alert(
                title: Text(message.titleKey),
                message: Text(message.detailKey),
                dismissButton: .default(Text("common.ok"))
            )
        }
    }

    private func exportCalibrationReport() {
        do {
            reportExport = CollisionCalibrationReportExport(
                fileURL: try store.createCalibrationReportExport()
            )
        } catch {
            alertMessage = AssistanceAlertMessage(
                titleKey: "assistance.error.title",
                detailKey: "assistance.collisionCalibration.report.exportError"
            )
        }
    }
}

private struct CollisionCalibrationCoverageCard: View {
    let summary: CollisionShadowCoverageSummary?
    let report: CollisionShadowCalibrationReportEnvelope?
    let isUnavailable: Bool

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                Label("assistance.collisionCalibration.coverage.title", systemImage: "chart.bar.xaxis")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(ViimColors.text)

                if isUnavailable {
                    Text("assistance.collisionCalibration.coverage.unavailable")
                        .font(.caption)
                        .foregroundStyle(ViimColors.warningText)
                } else if let summary, summary.sessionCount > 0 {
                    HStack(spacing: 8) {
                        CollisionCoverageMetric(
                            value: "\(summary.sessionCount)",
                            labelKey: "assistance.collisionCalibration.coverage.sessions"
                        )
                        CollisionCoverageMetric(
                            value: qualifiedGPSPercentage(summary),
                            labelKey: "assistance.collisionCalibration.coverage.gps"
                        )
                        CollisionCoverageMetric(
                            value: "\(summary.gapCount)",
                            labelKey: "assistance.collisionCalibration.coverage.gaps"
                        )
                    }
                    if let report {
                        HStack(spacing: 8) {
                            CollisionCoverageMetric(
                                value: gateLabel(report.payload.instrumentationStatus),
                                labelKey: "assistance.collisionCalibration.coverage.instrumentationGate"
                            )
                            CollisionCoverageMetric(
                                value: gateLabel(report.payload.candidateReviewStatus),
                                labelKey: "assistance.collisionCalibration.coverage.reviewGate"
                            )
                        }
                    }
                    HStack(spacing: 8) {
                        CollisionCoverageMetric(
                            value: monitoredDrivingPercentage(summary),
                            labelKey: "assistance.collisionCalibration.coverage.driving"
                        )
                        CollisionCoverageMetric(
                            value: candidateRate(summary),
                            labelKey: "assistance.collisionCalibration.coverage.candidateRate"
                        )
                        CollisionCoverageMetric(
                            value: reviewedRatio(summary),
                            labelKey: "assistance.collisionCalibration.coverage.reviewedRatio"
                        )
                    }
                    Text("assistance.collisionCalibration.coverage.detail \(summary.completedSessionCount) \(summary.unfinishedSessionCount) \(summary.motionErrorCount)")
                        .font(.caption2)
                        .foregroundStyle(ViimColors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                    Text("assistance.collisionCalibration.coverage.tripDetail \(summary.coveredTripCount) \(summary.eligibleTripCount) \(summary.unmatchedSessionCount) \(summary.estimatedMonitoredDistanceKm, specifier: "%.1f")")
                        .font(.caption2)
                        .foregroundStyle(ViimColors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                } else {
                    Text("assistance.collisionCalibration.coverage.empty")
                        .font(.caption)
                        .foregroundStyle(ViimColors.muted)
                }
            }
        }
        .accessibilityIdentifier("collisionCalibration.coverage")
    }

    private func qualifiedGPSPercentage(_ summary: CollisionShadowCoverageSummary) -> String {
        guard let ratio = summary.qualifiedGPSRatio else { return "--" }
        return ratio.formatted(.percent.precision(.fractionLength(0)))
    }

    private func monitoredDrivingPercentage(_ summary: CollisionShadowCoverageSummary) -> String {
        guard let ratio = summary.monitoringCoverageRatio else { return "--" }
        return ratio.formatted(.percent.precision(.fractionLength(0)))
    }

    private func candidateRate(_ summary: CollisionShadowCoverageSummary) -> String {
        guard let rate = summary.candidatesPerThousandMonitoredKm else { return "--" }
        return rate.formatted(.number.precision(.fractionLength(1)))
    }

    private func reviewedRatio(_ summary: CollisionShadowCoverageSummary) -> String {
        guard let ratio = summary.realCollisionRatioAmongReviewed else { return "--" }
        return ratio.formatted(.percent.precision(.fractionLength(0)))
    }

    private func gateLabel(_ status: CollisionShadowCalibrationGateStatus) -> String {
        switch status {
        case .insufficientEvidence:
            String(localized: "assistance.collisionCalibration.gate.insufficient")
        case .passed:
            String(localized: "assistance.collisionCalibration.gate.passed")
        case .failed:
            String(localized: "assistance.collisionCalibration.gate.failed")
        }
    }
}

private struct CollisionCalibrationReportExport: Identifiable {
    let fileURL: URL
    var id: URL { fileURL }
}

private struct CollisionCalibrationShareSheet: UIViewControllerRepresentable {
    let activityItems: [URL]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: activityItems, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

private struct CollisionCoverageMetric: View {
    let value: String
    let labelKey: LocalizedStringKey

    var body: some View {
        VStack(spacing: 3) {
            Text(value)
                .font(.headline.monospacedDigit())
                .foregroundStyle(ViimColors.text)
            Text(labelKey)
                .font(.caption2)
                .foregroundStyle(ViimColors.muted)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .background(ViimColors.background)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

private struct CollisionCalibrationCandidateCard: View {
    let candidate: CollisionShadowCandidate
    let onReview: (CollisionShadowReviewLabel) -> Void

    var body: some View {
        ViimCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("assistance.collisionCalibration.event.title", systemImage: candidate.vehicleType?.symbolName ?? "waveform.path")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(ViimColors.text)
                    Spacer()
                    Text(candidate.impactAt, format: .dateTime.day().month(.abbreviated).hour().minute())
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(ViimColors.muted)
                }

                if let vehicleType = candidate.vehicleType {
                    Text(vehicleType.titleKey)
                        .font(.caption)
                        .foregroundStyle(ViimColors.muted)
                }

                DisclosureGroup("assistance.collisionCalibration.technical") {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(String.localizedStringWithFormat(
                            String(localized: "assistance.collisionCalibration.peakG"),
                            candidate.peakUserAccelerationG
                        ))
                        Text(String.localizedStringWithFormat(
                            String(localized: "assistance.collisionCalibration.speedLoss"),
                            candidate.speedLossKmh
                        ))
                        if let prob = candidate.predictedProbability {
                            Text(String.localizedStringWithFormat(
                                String(localized: "assistance.collisionCalibration.probability"),
                                prob * 100
                            ))
                        }
                        if let tilt = candidate.gravityTiltChangeDeg {
                            Text(String.localizedStringWithFormat(
                                String(localized: "assistance.collisionCalibration.tiltDeg"),
                                tilt
                            ))
                        }
                        if let gpsDrop = candidate.gpsDropoutPost {
                            Text(gpsDrop
                                ? String(localized: "assistance.collisionCalibration.gpsDropout")
                                : String(localized: "assistance.collisionCalibration.gpsConfirmed"))
                        }
                        Text(candidate.algorithmVersion)
                    }
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(ViimColors.muted)
                    .padding(.top, 6)
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(ViimColors.text)

                Menu {
                    ForEach(CollisionShadowReviewLabel.allCases, id: \.rawValue) { label in
                        Button(label.titleKey) {
                            onReview(label)
                        }
                        .accessibilityIdentifier("collisionCalibration.label.\(label.rawValue)")
                    }
                } label: {
                    Label("assistance.collisionCalibration.labelAction", systemImage: "checkmark.bubble.fill")
                        .font(.caption.weight(.bold))
                        .frame(maxWidth: .infinity)
                        .frame(height: 40)
                }
                .buttonStyle(.borderedProminent)
                .tint(ViimColors.blue)
                .accessibilityIdentifier("collisionCalibration.candidate.\(candidate.id.uuidString)")
            }
        }
    }
}

private extension CollisionShadowReviewLabel {
    var titleKey: LocalizedStringKey {
        switch self {
        case .noUnusualEvent: "assistance.collisionCalibration.label.noUnusualEvent"
        case .hardBraking: "assistance.collisionCalibration.label.hardBraking"
        case .roadImpact: "assistance.collisionCalibration.label.roadImpact"
        case .phoneMovement: "assistance.collisionCalibration.label.phoneMovement"
        case .realCollision: "assistance.collisionCalibration.label.realCollision"
        case .uncertain: "assistance.collisionCalibration.label.uncertain"
        }
    }
}

private struct AssistanceHero: View {
    var body: some View {
        ZStack(alignment: .leading) {
            LinearGradient(
                colors: [Color(hex: 0x7A1010), ViimColors.red],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 78, weight: .bold))
                .foregroundStyle(.white.opacity(0.13))
                .offset(x: 210, y: 10)
            VStack(alignment: .leading, spacing: 6) {
                Text("assistance.title")
                    .font(.system(size: 28, weight: .heavy, design: .rounded))
                    .foregroundStyle(.white)
                Text("assistance.hero.detail")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white.opacity(0.82))
            }
            .padding(18)
        }
        .frame(height: 132)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

private struct AssistanceListRow: View {
    let icon: String
    let titleKey: LocalizedStringKey
    let detailKey: LocalizedStringKey
    let tint: Color
    var showsDivider = true

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 11) {
                Image(systemName: icon)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(tint)
                    .frame(width: 34, height: 34)
                    .background(tint.opacity(0.12))
                    .clipShape(Circle())
                Text(titleKey)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(ViimColors.text)
                Spacer(minLength: 8)
                HStack(spacing: 5) {
                    Text(detailKey)
                        .font(.caption.weight(.bold))
                        .foregroundStyle(ViimColors.muted)
                        .multilineTextAlignment(.trailing)
                        .lineLimit(2)
                        .minimumScaleFactor(0.75)
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(ViimColors.muted.opacity(0.7))
                }
            }
            .frame(minHeight: 48)

            if showsDivider {
                Divider()
                    .padding(.leading, 45)
            }
        }
    }
}

private struct SectionHeader: View {
    let titleKey: LocalizedStringKey

    var body: some View {
        Text(titleKey)
            .font(.system(size: 16, weight: .bold))
            .foregroundStyle(ViimColors.text)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 2)
    }
}

private struct EmergencyButton: View {
    @Environment(\.openURL) private var openURL
    let titleKey: LocalizedStringKey
    let phoneNumber: String?
    let tint: Color

    var body: some View {
        Button {
            if let phoneNumber,
               let url = URL(string: "tel://\(phoneNumber)") {
                openURL(url)
            }
        } label: {
            // Style sobre et uniforme : carte blanche, pastille de couleur,
            // numéro bien lisible. La couleur identifie, elle ne crie pas.
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Image(systemName: "phone.fill")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 24, height: 24)
                        .background(tint, in: Circle())
                    Spacer(minLength: 0)
                    Text(phoneNumber ?? "—")
                        .font(.system(size: 20, weight: .heavy, design: .rounded).monospacedDigit())
                        .foregroundStyle(ViimColors.inkNight)
                }
                Text(titleKey)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(ViimColors.inkNight)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .padding(12)
            .frame(maxWidth: .infinity, minHeight: 72, alignment: .leading)
            .background(ViimColors.cardWarm, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(tint.opacity(0.35), lineWidth: 1))
            .accessibilityLabel(Text(titleKey))
            .accessibilityValue(phoneNumber.map {
                String.localizedStringWithFormat(String(localized: "assistance.emergency.call"), $0)
            } ?? String(localized: "assistance.emergency.unavailable"))
        }
        .buttonStyle(.plain)
        .disabled(phoneNumber == nil)
        .opacity(phoneNumber == nil ? 0.65 : 1)
    }
}

private struct AssistanceLocationView: View {
    @EnvironmentObject private var onboardingStore: OnboardingStore
    @EnvironmentObject private var locationService: LocationService
    @EnvironmentObject private var protectionReadinessService: ProtectionReadinessService
    @State private var emergencyContacts: [EmergencyContact] = []
    @State private var isSharing = false
    @AppStorage("viim.contactsConsent") private var contactsConsent = false
    @State private var locationRequestState: AssistanceLocationRequestState = .searching
    @State private var alertMessage: AssistanceAlertMessage?

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if let location = currentLocation {
                    Map(
                        coordinateRegion: .constant(
                            MKCoordinateRegion(
                                center: location.coordinate,
                                span: MKCoordinateSpan(latitudeDelta: 0.01, longitudeDelta: 0.01)
                            )
                        )
                    )
                    .frame(height: 240)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                    ViimCard {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("assistance.location.coordinates")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(ViimColors.text)
                            Text(coordinatesText(location))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(ViimColors.muted)
                            Text("assistance.location.accuracy \(Int(location.horizontalAccuracy.rounded()))")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(location.horizontalAccuracy > 100 ? ViimColors.warningText : ViimColors.muted)
                            Button {
                                UIPasteboard.general.string = coordinatesText(location)
                                alertMessage = AssistanceAlertMessage(titleKey: "assistance.location.copied.title", detailKey: "assistance.location.copied.detail")
                            } label: {
                                Label("assistance.location.copy", systemImage: "doc.on.doc.fill")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.bordered)
                        }
                    }

                    Button {
                        shareLocation(location)
                    } label: {
                        Label(isSharing ? "assistance.location.sharing" : "assistance.location.share", systemImage: "paperplane.fill")
                            .font(.subheadline.weight(.bold))
                            .frame(maxWidth: .infinity)
                            .frame(height: 46)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(ViimColors.blue)
                    .disabled(!canUseManualAlerts || isSharing)
                } else {
                    AssistanceDetailView(
                        icon: locationRequestState.icon,
                        titleKey: locationRequestState.titleKey(for: locationService.authorizationState),
                        detailKey: locationRequestState.detailKey(for: locationService.authorizationState),
                        tint: locationRequestState.tint
                    )
                }
            }
            .padding(14)
        }
        .background(ViimColors.background.ignoresSafeArea())
        .navigationTitle("assistance.location.title")
        .task {
            reloadContact()
            locationService.prepareForForegroundUse()
            requestFreshLocation()
            try? await Task.sleep(nanoseconds: 10_000_000_000)
            if currentLocation == nil {
                locationRequestState = .timedOut
            }
        }
        .onChange(of: locationService.latestLocation) { _ in
            if currentLocation != nil {
                locationRequestState = .available
            }
        }
        .alert(item: $alertMessage) { message in
            Alert(
                title: Text(message.titleKey),
                message: Text(message.detailKey),
                dismissButton: .default(Text("common.ok"))
            )
        }
    }

    private var currentLocation: CLLocation? {
        // Précision négative = position invalide selon Core Location ; au-delà de 1 km la
        // position n'aide pas à localiser quelqu'un sur la route.
        guard let location = locationService.latestLocation,
              abs(Date().timeIntervalSince(location.timestamp)) <= 120,
              location.horizontalAccuracy >= 0,
              location.horizontalAccuracy <= 1_000 else {
            return nil
        }
        return location
    }

    private func reloadContact() {
        do {
            let storedContacts = try SecureEmergencyContactStore.shared.loadAll()
            emergencyContacts = storedContacts.compactMap(BurkinaPhoneNumber.normalizedContact)
            protectionReadinessService.updateEmergencyContacts(storedContacts)
        } catch {
            emergencyContacts = []
            protectionReadinessService.markEmergencyContactsUnavailable()
            ViimDiagnostics.log("protection.contacts.load context=locationShare failed=true")
        }
    }

    private func requestFreshLocation() {
        locationRequestState = .searching
        locationService.requestCurrentLocation()
    }

    private func shareLocation(_ location: CLLocation) {
        guard canUseManualAlerts else {
            alertMessage = AssistanceAlertMessage(
                titleKey: "assistance.error.title",
                detailKey: manualAlertsBlockingDetailKey
            )
            return
        }

        isSharing = true
        let consent = contactsConsent
        let contacts = emergencyContacts
        let driverName = onboardingStore.profile?.firstName
        Task { @MainActor in
            defer { isSharing = false }
            var firstError: Error?
            var sentCount = 0
            for contact in contacts {
                do {
                    try await BackendAPIClient.shared.shareLocation(
                        contact: contact,
                        driverName: driverName,
                        location: location,
                        contactsConsent: consent
                    )
                    sentCount += 1
                } catch {
                    if firstError == nil {
                        firstError = error
                    }
                }
            }

            if sentCount == contacts.count {
                alertMessage = AssistanceAlertMessage(titleKey: "assistance.location.shared.title", detailKey: "assistance.location.shared.detail")
            } else if sentCount > 0 {
                alertMessage = AssistanceAlertMessage(
                    titleKey: "assistance.send.partial.title",
                    detailKey: "assistance.send.partial.detail"
                )
            } else if let firstError {
                alertMessage = AssistanceAlertMessage(titleKey: "assistance.error.title", detailKey: AssistanceAPIErrorPresenter.detailKey(for: firstError, fallbackKey: "assistance.location.shared.error"))
            }
        }
    }

    private func coordinatesText(_ location: CLLocation) -> String {
        String(format: "%.6f, %.6f", location.coordinate.latitude, location.coordinate.longitude)
    }

    private var canUseManualAlerts: Bool {
        guard protectionReadinessService.snapshot.network == .online else {
            return false
        }
        if case .configuredUnverified = protectionReadinessService.snapshot.manualAlerts {
            return !emergencyContacts.isEmpty && contactsConsent
        }
        return false
    }

    private var manualAlertsBlockingDetailKey: LocalizedStringKey {
        if protectionReadinessService.snapshot.network == .offline {
            return "assistance.error.offline"
        }
        switch protectionReadinessService.snapshot.manualAlerts {
        case .unavailable:
            return "assistance.contacts.unavailable"
        case .needsCorrection:
            return "assistance.contacts.correctRequired"
        case .configuredUnverified where !emergencyContacts.isEmpty && !contactsConsent:
            return "assistance.error.consentRequired"
        case .notConfigured, .configuredUnverified:
            return "assistance.test.missingContact"
        }
    }
}

private struct EmergencyContactsView: View {
    let onChange: () -> Void
    @EnvironmentObject private var protectionReadinessService: ProtectionReadinessService
    @State private var contacts: [EmergencyContact] = []
    @State private var isContactStoreAvailable = true
    @State private var name = ""
    @State private var phoneNumber = ""
    @State private var alertMessage: AssistanceAlertMessage?

    var body: some View {
        Form {
            if !contacts.isEmpty {
                Section {
                    ForEach(Array(contacts.enumerated()), id: \.element.phoneNumber) { _, contact in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(contact.name)
                                .font(.body.weight(.semibold))
                            Text(contact.phoneNumber)
                                .font(.caption)
                                .foregroundStyle(ViimColors.muted)
                        }
                    }
                    .onDelete(perform: deleteContacts)
                } header: {
                    Text("assistance.contacts.listHeader \(contacts.count) \(SecureEmergencyContactStore.maximumContacts)")
                } footer: {
                    Text("assistance.contacts.deleteHint")
                }
            }

            if contacts.count < SecureEmergencyContactStore.maximumContacts {
                Section {
                    TextField("assistance.contacts.name.placeholder", text: $name)
                        .textContentType(.name)
                    TextField("assistance.contacts.phone.placeholder", text: $phoneNumber)
                        .keyboardType(.phonePad)
                        .textContentType(.telephoneNumber)

                    Button("assistance.contacts.add") {
                        addContact()
                    }
                    .disabled(!isContactStoreAvailable || !isValidContact)
                } header: {
                    Text("assistance.contacts.addHeader")
                } footer: {
                    Text("assistance.contacts.footer")
                }
            } else {
                Section {
                    Text("assistance.contacts.maxReached")
                        .font(.footnote)
                        .foregroundStyle(ViimColors.muted)
                }
            }
        }
        .viimKeyboardDismissal()
        .navigationTitle("assistance.contacts.title")
        .task {
            loadContacts()
        }
        .alert(item: $alertMessage) { message in
            Alert(
                title: Text(message.titleKey),
                message: Text(message.detailKey),
                dismissButton: .default(Text("common.ok"))
            )
        }
    }

    private var isValidContact: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            BurkinaPhoneNumber.normalize(phoneNumber) != nil
    }

    private func loadContacts() {
        do {
            contacts = try SecureEmergencyContactStore.shared.loadAll()
            isContactStoreAvailable = true
            protectionReadinessService.updateEmergencyContacts(contacts)
        } catch {
            contacts = []
            isContactStoreAvailable = false
            protectionReadinessService.markEmergencyContactsUnavailable()
            ViimDiagnostics.log("protection.contacts.load context=editor failed=true")
            alertMessage = AssistanceAlertMessage(
                titleKey: "assistance.error.title",
                detailKey: "assistance.contacts.unavailable"
            )
        }
    }

    private func addContact() {
        guard isContactStoreAvailable else { return }
        guard let normalizedPhoneNumber = BurkinaPhoneNumber.normalize(phoneNumber) else {
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.error.title", detailKey: "assistance.contacts.invalidPhone")
            return
        }

        var updatedContacts = contacts.filter { $0.phoneNumber != normalizedPhoneNumber }
        updatedContacts.append(
            EmergencyContact(
                name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                phoneNumber: normalizedPhoneNumber
            )
        )

        do {
            try SecureEmergencyContactStore.shared.saveAll(updatedContacts)
            contacts = updatedContacts
            name = ""
            phoneNumber = ""
            onChange()
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.contacts.saved.title", detailKey: "assistance.contacts.saved.detail")
        } catch {
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.error.title", detailKey: "assistance.contacts.error")
        }
    }

    private func deleteContacts(at offsets: IndexSet) {
        guard isContactStoreAvailable else { return }
        var updatedContacts = contacts
        updatedContacts.remove(atOffsets: offsets)

        do {
            try SecureEmergencyContactStore.shared.saveAll(updatedContacts)
            contacts = updatedContacts
            onChange()
        } catch {
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.error.title", detailKey: "assistance.contacts.error")
        }
    }
}

private struct MedicalProfileView: View {
    let onChange: () -> Void
    @State private var profile: MedicalProfile = .empty
    @State private var alertMessage: AssistanceAlertMessage?
    /// Faux tant que la lecture du trousseau n'a pas réussi : enregistrer une fiche vide
    /// écraserait alors une fiche existante mais momentanément illisible.
    @State private var loadSucceeded: Bool?  // nil : lecture en cours

    var body: some View {
        Form {
            if loadSucceeded == false {
                Section {
                    Text("assistance.medical.loadError")
                        .font(.caption)
                        .foregroundStyle(ViimColors.red)
                    Button("common.retry") { loadProfile() }
                }
            }
            Section {
                TextField("assistance.medical.bloodType", text: $profile.bloodType)
                TextField("assistance.medical.allergies", text: $profile.allergies)
                TextField("assistance.medical.conditions", text: $profile.conditions)
                TextField("assistance.medical.medications", text: $profile.medications)
                TextField("assistance.medical.cnib", text: $profile.cnib)
            } header: {
                Text("assistance.medical.title")
            } footer: {
                Text("assistance.medical.privacy")
            }

            Section {
                Button("assistance.medical.save") {
                    saveProfile()
                }
                .disabled(loadSucceeded != true)

                Button("assistance.medical.delete", role: .destructive) {
                    deleteProfile()
                }
            }
        }
        .viimKeyboardDismissal()
        .navigationTitle("assistance.medical.title")
        .task {
            loadProfile()
        }
        .alert(item: $alertMessage) { message in
            Alert(
                title: Text(message.titleKey),
                message: Text(message.detailKey),
                dismissButton: .default(Text("common.ok"))
            )
        }
    }

    private func loadProfile() {
        do {
            profile = try SecureMedicalProfileStore.shared.load() ?? .empty
            loadSucceeded = true
        } catch {
            ViimDiagnostics.log("medical.load.failed")
            loadSucceeded = false
        }
    }

    private func saveProfile() {
        guard loadSucceeded == true else { return }
        do {
            try SecureMedicalProfileStore.shared.save(profile)
            onChange()
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.medical.saved.title", detailKey: "assistance.medical.saved.detail")
        } catch {
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.error.title", detailKey: "assistance.medical.error")
        }
    }

    private func deleteProfile() {
        do {
            try SecureMedicalProfileStore.shared.delete()
            profile = .empty
            loadSucceeded = true
            onChange()
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.medical.deleted.title", detailKey: "assistance.medical.deleted.detail")
        } catch {
            alertMessage = AssistanceAlertMessage(titleKey: "assistance.error.title", detailKey: "assistance.medical.error")
        }
    }
}

private struct AssistanceDetailView: View {
    let icon: String
    let titleKey: LocalizedStringKey
    let detailKey: LocalizedStringKey
    let tint: Color

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: icon)
                .font(.system(size: 34, weight: .bold))
                .foregroundStyle(tint)
                .frame(width: 72, height: 72)
                .background(tint.opacity(0.12))
                .clipShape(Circle())
            Text(titleKey)
                .font(.system(size: 22, weight: .heavy, design: .rounded))
                .foregroundStyle(ViimColors.text)
                .multilineTextAlignment(.center)
            Text(detailKey)
                .font(.body)
                .foregroundStyle(ViimColors.muted)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(22)
        .background(ViimColors.background.ignoresSafeArea())
        .navigationTitle(titleKey)
    }
}

private struct AssistanceAlertMessage: Identifiable {
    let id = UUID()
    let titleKey: LocalizedStringKey
    let detailKey: LocalizedStringKey
}

private enum AssistanceLocationRequestState {
    case searching
    case available
    case timedOut

    var icon: String {
        switch self {
        case .searching, .available:
            return "location.viewfinder"
        case .timedOut:
            return "location.slash.fill"
        }
    }

    var tint: Color {
        switch self {
        case .searching, .available:
            return ViimColors.blue
        case .timedOut:
            return ViimColors.warning
        }
    }

    func titleKey(for authorizationState: LocationAuthorizationState) -> LocalizedStringKey {
        if authorizationState == .denied || authorizationState == .restricted {
            return "assistance.location.permission.title"
        }

        switch self {
        case .searching, .available:
            return "assistance.location.searching.title"
        case .timedOut:
            return "assistance.location.unavailable.title"
        }
    }

    func detailKey(for authorizationState: LocationAuthorizationState) -> LocalizedStringKey {
        if authorizationState == .denied || authorizationState == .restricted {
            return "assistance.location.permission.detail"
        }

        switch self {
        case .searching, .available:
            return "assistance.location.searching.detail"
        case .timedOut:
            return "assistance.location.unavailable.detail"
        }
    }
}

private enum AssistanceAPIErrorPresenter {
    static func detailKey(for error: Error, fallbackKey: LocalizedStringKey) -> LocalizedStringKey {
        guard let apiError = error as? BackendAPIError else {
            return fallbackKey
        }

        switch apiError {
        case let .apiStatus(statusCode, code) where statusCode == 422 && code == "invalid_contact":
            return "assistance.error.invalidContact"
        case let .apiStatus(statusCode, code) where statusCode == 503 && code == "newagent_unavailable":
            return "assistance.error.whatsappUnavailable"
        case .network(.notConnectedToInternet), .network(.networkConnectionLost):
            return "assistance.error.offline"
        case .network(.timedOut):
            return "assistance.error.timeout"
        case .contactsConsentRequired:
            return "assistance.error.consentRequired"
        default:
            return fallbackKey
        }
    }
}
