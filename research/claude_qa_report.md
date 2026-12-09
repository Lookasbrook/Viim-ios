# Viim — End-User QA & Product Design Audit

**Date:** 2026-12-09 · **Scope:** Accueil, Conduite, Prévention, Assistance, Profil, fuel cost / auto-pricing · **Platforms:** iOS (SwiftUI) + Android (Compose)
**Method:** static read of every screen file + every user-visible string (`fr.lproj/Localizable.strings`, `res/values/strings_viim.xml`, `viim-prevention-pack-v1.json`). Not yet checked on a device: run `/ios-qa` and an Android device pass to confirm truncation findings at 320–360 pt widths and with Dynamic Type / font scale ≥ 1.3.

Path prefixes:
- `iOS:` = `Viim-ios/ios/Viim/`
- `AND:` = `Viim-android-rewrite/android/app/src/main/`

---

## TL;DR — the five problems that matter most

1. **Users can read Viim's internal notes.** Kalman/RTS/ZUPT/VSP/6-DOF, DBSCAN, SAAQ, SPVM, "analyse Colab", "Porte instrumentation", "preuves de collecte", "Frames avec GPS qualifié", "MapKit", "trousseau"… all appear in production UI. Almost every card ends with a defensive caveat ("Cela ne prouve pas…", "jamais en temps réel…"). The app reads like an audit log instead of something that helps you drive.
2. **Fuel cost is dead on arrival.** The default price is `unverifiedDefault`, so it can never be used for a cost. Burkina has no price source at all (`OfficialFuelPriceLookupRoute` returns `.unavailable` for anything that isn't `CA`). Currency comes from the phone's locale instead of GPS. The lookup is a manual button buried in Profil. Result: Accueil shows **"À renseigner"** as the cost for nearly every new user.
3. **Assistance is upside down.** The first card is "Santé de la collecte" (telemetry) and the emergency call buttons sit at the bottom. Emergency numbers are chosen from `profile.country` (set at onboarding), not from where the user is right now.
4. **Prévention asks the user what country they're in** (BF/CA segmented control) while GPS already knows. All 18 Burkina zones carry an orange **"À vérifier"** badge, which tells users the data is unreliable.
5. **"Weather" advice is a calendar, not weather.** It tells a Canadian driver about winter in sunny April, and shows rain advice all year round. There is no live weather source on either platform.

---

## 1. Developer / engineering / audit jargon and clutter to REMOVE

### 1.1 Delete these outright (whole component)

| # | Where | What users see | Action |
|---|---|---|---|
| J1 | iOS:`Features/Conduite/ConduiteView.swift:119,721` (`VNextEnginesCard`) · AND:`ui/driving/ConduiteScreen.kt:84,105` (`VNextEnginesInfoCard`) | "Moteurs de précision Viim V-Next" / "Moteurs Viim V-Next" + "Filtrage GPS Kalman RTS + ZUPT, seuils dynamiques et courbe VSP…", "Filtre Kalman 2D/1D + lissage RTS & ZUPT…", "Courbe VSP active : Moto 125cc (rendement optimal 25–48 km/h)", "Calibration 6-DOF en observation seule", plus a `cpu.fill` icon and a green **"Actif"** chip | **Delete the card on both platforms** and the strings `driving.vnext.*` / `driving_vnext_*`. If you want to keep the useful fact, turn "optimal 25–48 km/h" into a plain eco tip ("À moto, rouler régulièrement entre 25 et 50 km/h consomme le moins").|
| J2 | iOS:`Features/Assistance/AssistanceView.swift:174-193` · AND:`ui/assistance/AssistanceScreen.kt` (first card) | "Santé de la collecte" + "7 j : N preuves GPS · N trajets enregistrés · N rejetés · N récupérés" | **Remove from Assistance.** This is telemetry. If it's needed for support, put it under Profil › "Diagnostic" (collapsed). |
| J3 | iOS:`AssistanceView.swift:224-259` · AND:`AssistanceScreen.kt` collision card | Card "Détection automatique de collision" whose only content is "Alertes automatiques indisponibles" + a 3-line disclaimer | **Hide the card entirely until the feature ships.** Advertising a missing safety feature on the emergency screen erodes trust. (The review button is already `#if DEBUG` / `BuildConfig.DEBUG`; keep that.) |
| J4 | iOS:`Features/Accueil/AccueilView.swift:92,164-196` (`statusCard`) · AND:`ui/home/AccueilScreen.kt` status card | 5-row status table: Détection de trajet / **Santé de la collecte** / **Détection de collision — "Non disponible — alertes manuelles uniquement"** / Alerte famille — "Configurée — livraison non vérifiée" / Connexion réseau | **Remove the card.** Keep a single readiness pill (see §2). Move "Alerte famille : à configurer" into a one-time CTA card ("Ajoutez un proche à prévenir"). Network status: drop it; show an offline banner only when relevant. |
| J5 | iOS:`AccueilView.swift:55` (`AutoDetectionStatusCard`) · AND:`AccueilScreen.kt` readiness card | "Suivi de trajet" card, which in the *healthy* state reads: "Les prérequis iOS/Android sont configurés. La capture réelle doit être confirmée par un prochain trajet écran verrouillé." + "Arrière-plan configuré" + "--" speed | **Show this card only when something is broken** (permission missing, background denied). When everything is fine, show nothing. |
| J6 | iOS:`Features/Prevention/PreventionView.swift:735` · AND:`PreventionScreen.kt:103` | "Repères historiques et saisonniers embarqués hors ligne — aucune donnée trafic ou météo en temps réel." / `dataNatureNote` in orange: "Zones et conseils statiques issus de données historiques et du calendrier. Jamais de trafic, météo ou état routier en temps réel." | Delete. |
| J7 | iOS:`PreventionView.swift:715` · AND:`PreventionScreen.kt` (`evidenceNote`) | Statistical footnotes under the advice, e.g. "Par collision déclarée, part grave/mortelle moto vs voiture : 5.37x à Montréal (SPVM, 4.25% vs 0.79%) et 9.67x au Québec (SAAQ 2022…)", "Toronto : 41.6% des KSI codés conduite agressive", and **"Aucune donnée chiffrée burkinabè dans l'analyse Colab."** | **Never render `evidence_note`**; it's internal provenance. Note that a Burkinabè user currently sees Montréal/Québec stats in the "standard" briefing. |
| J8 | iOS:`PreventionView.swift:865` · AND:`PreventionScreen.kt:252` (`zone.source`) | Each zone row prints its source, e.g. "SPVM / Données ouvertes Montréal — 1128 collisions… (regroupement DBSCAN…)", "Axe signalé comme accidentogène d'après des communications publiques ONASER… document source non archivé — classement à vérifier. Données historiques, pas d'état routier en temps réel.", "Le fichier SAAQ 2022 exploité n'est pas géolocalisé finement… à valider" | Delete from the row. Optionally add an "ⓘ Sources" sheet at the bottom of the card that lists source *names* only (SPVM, Ville de Toronto, ONASER). |
| J9 | iOS:`PreventionView.swift:848` · AND:`PreventionScreen.kt` status pill | **"Données officielles" / "Source officielle"** (grey/green) vs **"À vérifier"** (orange) on each zone. All 18 BF zones are "À vérifier". | Remove the badge. If a zone isn't trustworthy enough to show without a warning, don't ship it. Otherwise show it like the rest. |
| J10 | iOS:`Localizable.strings` `companion.zones.observedCountFormat` | "1128 collisions historiques · 61 graves/mortelles" | Replace with the severity chip only, or a plain "Très accidentogène". |
| J11 | iOS:`Features/Prevention/PreventionView.swift:779` · AND:`PreventionScreen.kt:124-133` | Manual **Burkina Faso / Canada** country switcher (segmented control / FilterChips) | **Remove.** Region is already classified from GPS (`PreventionRegion.classify`). Show only the zones for the detected region, sorted by distance. Unknown region → short "Activez la localisation pour voir les zones près de vous" + button. |
| J12 | AND:`res/values/strings_viim.xml` `prevention_zones_sectionTitle` | "Zones à risque (Burkina Faso & Canada)" | → "Zones à risque près de vous". |

### 1.2 Rewrite these strings (keep the feature, lose the jargon)

| Key (iOS / Android equivalent) | Current | Proposed |
|---|---|---|
| `collection.health.*` (all 9) | "Preuves de collecte indisponibles", "Aucune preuve de collecte récente", "En attente d'une première preuve de collecte", "Fraîcheur non vérifiable après redémarrage ou changement d'horloge", "Enregistrement local à vérifier" | Only show in Diagnostic. If one must surface: "Trajets non enregistrés depuis X jours — vérifier les réglages". |
| `home.monitoring.status.gpsConfirming` | "Confirmation GPS active" | "Trajet en cours" |
| `home.monitoring.status.passiveWakeup` | "Arrière-plan configuré" | "Prêt" |
| `location.trip.starting` / `stopping` | "Début/Fin de trajet en confirmation" | "Démarrage…" / "Arrivée…" |
| `home.monitoring.readiness.wakeupHeadline/Detail` | "Réveil automatique non configuré… mécanisme de réveil automatique" | "Viim ne peut pas encore détecter vos trajets automatiquement. Ouvrir les réglages." |
| `home.status.familyAlert.unverified`, `assistance.contacts.configuredUnverified` | "Configurée — livraison non vérifiée" | "N proche(s) enregistré(s)". Offer "Envoyer un test" as the verification. |
| `home.modeMismatch.detailFormat` | "Vos capteurs indiquent un trajet en %@ (**confiance 87 %**)…" | "Ce trajet ressemble à un trajet en %@. Vous roulez en %@ ?" (drop the %). |
| `home.capture.*` | "Le brouillon est conservé et sera retenté automatiquement." / "aucun doublon n'a été créé." | Show only the failure case: "Trajet pas encore enregistré, nouvel essai automatique." Hide persisted/duplicate entirely (the trip appearing in the list is the confirmation). |
| `home.summary.persistenceError` | Chip "Mise à jour" in **red** | Wrong meaning + scary colour. → "Synchronisation…" neutral, or hide. |
| `home.recentTrips.needsReview`, `metric.reason.tripNeedsReview.short`, `trip.quality.confidence.needsReview`, AND `home_hero_readiness_attention` | "À vérifier" (red chip on trip cards; hero pill on Android) | Trip: "GPS faible" in grey. Hero: say what's wrong ("Localisation requise"). The user can't "verify" anything. |
| `metric.reason.syncEngineMissing.*` | "Local seulement — Aucune synchronisation serveur des trajets n'est active." | Hide. |
| `driving.score.technicalThresholdChip`, `driving.criteria.speed.detail(.real)`, `driving.performance.detail`, `prevention.challenge.detail` | "Seuil technique", "seuil technique du type de véhicule, pas à la limitation réelle…", "calculé sur le seuil technique Viim" | Remove the chip. Speed detail: "Basé sur vos vitesses habituelles en ville et sur route." Challenge: "5 trajets d'affilée avec un score Vitesse ≥ 90 → badge Bronze." |
| `driving.score.gpsChip`, `driving.score.partialChip` | "Critères GPS", "Critères partiels" | Remove. |
| `driving.criteria.smoothness.detail.real`, `driving.criteria.eco.detail.real` | "…compatibles avec des accélérations ou freinages francs ; ce sont des estimations, pas des mesures du véhicule." / "…à-coups GPS… l'état du moteur n'est pas connu." | "Accélérations et freinages brusques." / "Vitesse régulière, peu de ralenti." |
| `driving.portrait.explanation` | "…indicateurs estimés et ne certifient ni les limitations routières ni l'état mécanique du véhicule." | "Calculé à partir de vos trajets des 30 derniers jours." |
| `driving.performance.cityAverage` | "Comparaison Ouagadougou disponible avec les données communautaires." | Remove until shipped. It's hard-coded to Ouagadougou even for Canadian users. |
| `driving.criteria.vigilance.detail`, `driving.criteria.comingSoon`, `driving.badges.status` "À débloquer" (with no badges list) | "Les distractions… dans une prochaine version" | Remove "à venir" placeholders from production. |
| `driving.eco.litersRangeFormat`, `trip.fuelEvidence.modeled*RangeFormat` | "3.1–4.2 L (**centre** 3.6)" | "≈ 3,6 L". Ranges + centre are for engineers. |
| `driving.eco.*CoverageSuffixFormat` | " · carburant 3/5 trajets · coût 2/5 trajets" | Remove. |
| `home.metric.cost.subtotal.label` | "Sous-total estimé" | "Carburant (estimé)". |
| `format.money.unavailable` | "À renseigner" (inside the cost tile) | Hide the tile, or tap-through to a "Prix du carburant" sheet with a CTA. |
| `trip.quality.evidence.*`, `trip.fuelEvidence.*` (Trip detail) | "Preuve de l'estimation", "Versions de calcul", "Résolution de la référence", "Zéro physique — vélo", "Historique non qualifié", "Prix figé", "Effet conduite GPS × 1.08", "Plage prudente non calibrée : distance GPS validée × référence véhicule × …" | Collapse everything into a closed-by-default "Comment c'est calculé ?" disclosure with 3 plain lines: distance, consommation, prix/L. Delete formula versions entirely. |
| `profile.fuelCalibration.*` | "Calibration par pleins", "Preuves utilisées: 2 intervalles · 340 km", "former 2 intervalles fiables", "méthode plein à plein" | Section "Ma consommation réelle". "Faites le plein complet 3 fois pour mesurer votre vraie consommation." Show "Consommation mesurée : 3,1 L/100 km". |
| `profile.vehicleData.*` | "Variante officielle vérifiée", "Moyenne indicative du modèle", "Fiche officielle enregistrée avec sa provenance", privacy paragraph | "Version du véhicule", "Consommation : 6,2 L/100 km". Shorten privacy to one line. |
| `profile.fuel.*` | "Prix public officiel chargé. La zone et la date de la preuve sont indiquées ci-dessus.", "Source publique officielle · %@ · données du %@", "…aucune source publique officielle qualifiée pour cette localité…il restera identifié comme fourni par vous.", "…selon la fréquence de leur source." | See §3 for the redesign. Copy: "Prix moyen à Montréal · 1,62 $/L · 2 déc." / "Prix à la pompe au Burkina : 850 FCFA/L". |
| `companion.briefing.voiceToggleHint`, AND `prevention_companion_voiceSub` | "(≤ 6/h, hors arrêt)" / "(max 6/h, espacées d'au moins 90 s)" | "Une annonce courte quand vous approchez d'une zone dangereuse." |
| `companion.zones.subtitle` | "Triées par proximité si le GPS est disponible. Jamais de signalement temps réel." | Remove. |
| `prevention.dangerZones.source`, `.upcoming`, `prevention.road.placeholder`, `prevention.dangerZones.canada.source/.upcoming` | "Référence ONASER embarquée…À vérifier avant le trajet." / "…arriveront avec le geofencing." | Remove. Geofencing already ships (approach banner + voice). The copy is stale. |
| `assistance.manualAlerts.detail` | "…uniquement un message de test… Il ne confirme pas qu'une détection automatique est active." | "Vérifiez que vos proches reçoivent bien vos alertes WhatsApp." |
| `assistance.test.success.detail`, `assistance.location.shared.detail` | "Le serveur a accepté la demande…" | "Message envoyé. Demandez à votre proche s'il l'a reçu." |
| `assistance.test.error`, `assistance.error.whatsappUnavailable` | "…configuration du serveur", "Serveur WhatsApp indisponible" | "Envoi impossible. Réessayez ou appelez directement." |
| `assistance.contacts.footer`, `assistance.medical.privacy`, `.saved.detail`, `.error`, `assistance.contacts.error` | "trousseau de l'iPhone" (also present in Android strings) | "stocké de façon sécurisée sur ce téléphone". Android says "iPhone"/"trousseau" too: fix the copy. |
| `assistance.hospitals.screen.detail` (both) | "La recherche **MapKit** des hôpitaux proches sera branchée après validation terrain…" (on **Android**, too) | Remove, or ship the feature (Android: Maps intent `geo:0,0?q=hôpital`). |
| `assistance.report.detail`, `assistance.towing.detail` | "…arrive dans la prochaine étape" | Remove until shipped. |
| `assistance.footer.publisher` + `assistance.medical.privacy` at the bottom of Assistance | Legal / storage footers on the emergency screen | Move to Profil › À propos. |
| `vehicle.photo.unavailable` | "Aucune photo vérifiée pour ce modèle — silhouette générique affichée." | Remove. A silhouette needs no apology. Also drop "· modifiée" from `VehiclePhotoCreditLine` and make it a small ⓘ. |
| `persistence.recovery.*` | "…aucune base vide n'a été créée." | "Vos trajets sont en sécurité. Redémarrez l'app." |
| `prevention.zone.rank1..3`, AND `prevention_zones_rankFormat` | "zone n°1" / "· n°2" appended to titles | Remove ranks (the pack's own `honesty_rules` say not to show rank for `a_verifier` zones, and all BF ranked zones are `a_verifier`). |
| `assistance.collisionCalibration.*` (≈40 strings: "Porte instrumentation", "Frames avec GPS qualifié", "Candidats / 1 000 km", "Score modèle 6-DOF", "Bascule gravité", "Exporter le rapport agrégé"…) | DEBUG only today | Verify they never reach release builds. Move them to a debug-only strings table so translators and QA don't treat them as product copy. |

### 1.3 Mixed tone ("tu" vs "vous")
`home.collectionStalled.*` uses **tu** ("Viim n'enregistre pas tes trajets… Passe sur « Toujours »"). Everything else uses **vous**. Pick **vous** everywhere.

---

## 2. Layout / hierarchy / truncation / redundancy bugs

### 2.1 Accueil

| # | Platform | Bug | Fix |
|---|---|---|---|
| A1 | iOS | **The same trip status is shown four times.** The hero pill (`AccueilView.swift:537`), the `VehicleTrackingCard` chip, the `AutoDetectionStatusCard` (status + detail), and the `statusCard` row "Détection de trajet" all say "Arrière-plan configuré" / "Confirmation GPS active". | One indicator: the hero pill. Delete the other three (see J4/J5). |
| A2 | iOS | Hero pill is `.lineLimit(1)` and shares a row with the "Viim." wordmark. "Début de trajet en confirmation" and readiness strings like "Autorisation à confirmer" **truncate with "…"** on 375-pt screens. The vehicle icon is in the pill too. | Short status words (≤ 12 chars: "Prêt", "En route", "Action requise"). Move the vehicle icon out. |
| A3 | Android | The screen title "Accueil" (28 sp) sits **above** a hero that says "Viim." again. That's two headers. The greeting switches to "Bonsoir" at **17 h** on Android and **18 h** on iOS. | Drop the "Accueil" text header (keep the profile icon in the hero). Align the cut-off (18 h). |
| A4 | Android | The hero pill shows **"À vérifier"** whenever readiness ≠ READY. It's vague, and it's the same text as the bad-trip chip. | Say the actual problem: "Localisation requise". |
| A5 | iOS | `DailySummaryCard`: a 3-column `LazyVGrid` with **5 tiles**. Row 2 has 2 tiles and a hole. The score tile is 34 pt next to 17 pt neighbours, so the baselines don't line up. The cost tile holds a **range** ("1 250–1 480 XOF") squeezed into ⅓ width at `minimumScaleFactor(0.65)`, which comes out tiny or truncated. | Layout: big score on the left; a 2×2 grid on the right (Distance, Durée, Trajets, Carburant). Cost = single value "≈ 1 360 FCFA". |
| A6 | Android | **The daily summary has no fuel-cost tile at all** (4 tiles), but iOS has one. Android uses raw `summary.avgScore`; iOS uses `TripMetricsCalculator.summaryScoreMetric`, so scores may differ. The "En attente" chip condition differs too (`includedTripCount` vs iOS `candidateTripCount`). | Port the iOS logic and add the cost tile. |
| A7 | Android | **Destructive one-tap: mode-mismatch "Changer"** (`AccueilScreen.kt` ~l.120-130) saves `vehicleBrand = ""`, `vehicleModel = ""`, `vehicleYear = ""`, `vehicleSpecification = null`. A false "Voiture" detection (e.g. riding in a taxi) **wipes the user's moto profile and fuel spec**. iOS only navigates to Profil. | Navigate to the vehicle picker with the detected type preselected. Never clear data without a confirmation step. |
| A8 | Both | Card order. The actual value (today's summary, recent trips) is below 3–5 status/system cards. On a first launch the user sees: hero → vehicle → readiness → (capture outcome) → summary of zeros → 5-row status table → "Aucun trajet". | Order: Hero (+status pill) → *only-if-broken* action card → Trajet en cours (if active) → Résumé du jour → Trajets récents. Banners (approach, mismatch) at the top as they are now. |
| A9 | iOS | `RecentTripCard` packs a 4-pt accent bar + 70-pt map preview + date + chip + 2 labels into one row. Date `lineLimit(1)` + chip on the same line truncates "Aujourd'hui, 18:42" on small phones. | Put the chip under the date, or drop the chip for reliable trips (only show "GPS faible"). |
| A10 | iOS | `ActiveTripStatusCard` duration is computed from `Date()` in `body` without a timer, so it only updates when location publishes. It can freeze while stopped at a light. | Drive it with `TimelineView(.periodic(from:by: 1))`. |
| A11 | Android | Active-trip card shows only the speed. No distance/duration (iOS shows 3 tiles). | Parity with iOS. |
| A12 | Both | `CaptureOutcomeCard` "Dernier trajet enregistré" stays on screen indefinitely. | Auto-dismiss after ~5 s, or show only on failure. |
| A13 | Both | Family-alert tone is inverted between platforms. NotConfigured is blue on iOS but warning on Android. ConfiguredUnverified is warning on iOS but blue on Android. On Android `NeedsCorrection` shows the **wrong string** ("Contacts indisponibles" instead of "Contact à corriger"). | Moot if J4 is applied. Otherwise align. |

### 2.2 Conduite

| # | Platform | Bug | Fix |
|---|---|---|---|
| C1 | Both | The V-Next card (J1) is the **last thing** on iOS. On Android it sits **between** "Portrait détaillé" criteria and the advice card, splitting the section. | Delete. |
| C2 | Both | "Écoconduite ce mois-ci" shows **fuel used + money spent**, not eco-driving. Empty state "Avec vos prochains trajets" is a fragment. The period is "30 derniers jours", not "ce mois-ci". On iOS the trailing value is a run-on string: "≈ 3.1–4.2 L (centre 3.6) · 2 550–3 400 XOF · carburant 3/5 trajets · coût 2/5 trajets", right-aligned next to the title, so it wraps 3–4 lines. | Rename to "Carburant (30 jours)". Two big values: "≈ 3,6 L" and "≈ 3 000 FCFA". The eco score goes in the criteria list. |
| C3 | Both | Performance card title is a **sentence** ("Score moyen calculé sur 4 trajets parmi 6 fiables.") next to the ring, plus a "Critères GPS" chip and a paragraph. Score ring + sentence + chip + paragraph = 4 elements to say one number. | Title "Score de conduite", ring, subline "Sur 6 trajets". |
| C4 | iOS | `driving.period` floats as centred caption text **between** the hero and the section title. Android puts it inside the hero. | Put it inside the hero (Android does it better). |
| C5 | Both | "Badges de conduite — À débloquer" is a dead row (no tap, no list). | Remove, or make it open a badges list. |
| C6 | Both | "Conseil pratique — Après vos premiers trajets, Viim vous proposera…" shows **forever**, even after 100 trips. | Generate the advice from the weakest criterion (e.g. smoothness < 70 → "Anticipez vos freinages"), or hide it. |
| C7 | iOS | "Voir mon style de conduite" opens a detail view that **repeats** the hero + the same 3 criterion cards already on the main screen. | Either the main screen shows the summary and the detail shows the criteria, or drop the button. |
| C8 | Android | Hero distance uses `"%.0f"` with label "km", while iOS uses `DrivingValueFormatter` ("12,4 km"). Inconsistent precision. | Use the shared formatter. |
| C9 | Both | Smoothness card shows a "À venir" chip in orange when there's no data yet. Orange reads as a warning. | Neutral grey, or hide the criterion until there's data. |

### 2.3 Prévention

| # | Platform | Bug | Fix |
|---|---|---|---|
| P1 | Both | Manual BF/CA switcher (J11). Also when region is **unknown**, Android still lists **Burkina** zones by default (`selectedCountry = "BF"`) under a "position inconnue" text. A Canadian with GPS off sees Ouagadougou streets. | Auto-region; hide the zones list when unknown. |
| P2 | iOS | Unknown-region card title is "Zones à risque — **Ouagadougou**" (`prevention.dangerZones.title`) even though the region is unknown. | "Zones à risque près de vous". |
| P3 | Both | The briefing card (Compagnon de route) has **6 text blocks**: title, chip, headline, advice, evidence note, divider, toggle + hint, honesty footer (iOS). Android adds "Conseil Moto" tag + orange data-nature note + "Hors ligne" chip. | Headline + 1 sentence of advice + voice toggle. That's it. |
| P4 | Both | **Two "road advice" surfaces say the same thing.** The Compagnon briefing (seasonal rain/harmattan/winter/night) and the "Conseils de route" card (rain/harmattan/winter/night again). | Merge into one "Conditions de route" card driven by live weather (see §4). |
| P5 | Both | "Conseils de route" always shows **"Conseil en cas de pluie"**, including Canada in January and Burkina in the dry season. Night advice shows at noon. Advice is not filtered by vehicle (moto vs car). | Context-driven only (§4). |
| P6 | Android | Zone row = title + city + distance + severity chip in **one Row**. Long titles ("Québec — échangeur A-40 Félix-Leclerc / A-73 Henri-IV · n°2") wrap 3 lines in ~55% width. Source text + badge add another 2–4 lines per zone, so 5 zones ≈ a full screen. | Title (2-line max, ellipsis) / distance · severity on line 2 / tip on line 3. Remove source & badge. |
| P7 | iOS | "Voir les %d zones" / "Afficher moins" are **hard-coded French literals** (`PreventionView.swift:799`), not localized keys. | Use keys (Android already has `prevention_zones_showAll/showLess`). |
| P8 | Both | Inconsistent zone page size: iOS shows 6, Android 5. Android adds a "N zones" chip; iOS a "Référence" chip. | Align (5), drop both chips. |
| P9 | iOS | The challenge card and the Maintenance card share `staggeredAppear(index: 4)`, so they animate in at the same time. | index 5. |
| P10 | Both | Maintenance shows "Chaîne" for **cars** if the store is misconfigured. Verify that `MaintenanceStore.configure(vehicleType:)` excludes the chain for voiture. The odometer is entered in two places (Prévention + Profil) with different labels ("Activer" vs "Enregistrer l'odomètre"). | One entry point; same label. |
| P11 | Android | Title "Prévention" is green; Assistance is red; Conduite/Accueil navy. Per-tab title colours look accidental. | Single title colour; use accent colour in icons only. |

### 2.4 Assistance

| # | Platform | Bug | Fix |
|---|---|---|---|
| S1 | Both | **Hierarchy is inverted.** The order today is telemetry → test-message → missing-feature card → location/contacts/medical → **Urgences (call buttons)** at the bottom. The hero says "Vos actions rapides en cas d'incident". | Order: **Urgences** (big call buttons, top) → "Partager ma position" (primary) → Mes proches → Fiche médicale → (Test message inside the Contacts screen). |
| S2 | Both | **Emergency numbers are chosen from `profile.country`** (onboarding), not the current GPS region. A Burkinabè user travelling in Canada gets "Appeler le 18/17". "Autre" shows disabled buttons with "Numéro non vérifié". | Use `PreventionRegion.classify` (or the reverse-geocoded ISO code) first, fall back to the profile. Add 112 as an international fallback; never show a disabled emergency button. |
| S3 | Both | Canada shows **two identical buttons** ("Sapeurs-pompiers — Appeler le 911" / "Police — Appeler le 911"). | When the numbers are equal, show one full-width "Urgences — 911". |
| S4 | Android | Location / Contacts / Medical rows render a `StatusRow` **and then** a `TextButton` repeating the same title (`AssistanceScreen.kt:144,146,149`). Every item appears twice, and the row itself isn't tappable. | Make the row clickable; delete the TextButtons. |
| S5 | Android | **Wrong error copy.** Assistance errors use title `home_capture_rejected_title` = "**Trajet non enregistré**" (`AssistanceScreen.kt:78`). The test-message failure reuses the *location-share* error. | Use `assistance_error_title` / `assistance_test_error`. |
| S6 | Android | **Test message & location share go to the first valid contact only** (`firstOrNull`, l.112, l.227). iOS sends to all. The success text implies all contacts were reached. | Loop over all contacts and report partial success (port the iOS logic). |
| S7 | Android | A consent checkbox sits inside the "Alertes manuelles" card. Unchecked by default, it silently disables both the test **and** the location share in another screen, with no explanation shown there. | Ask for consent once, when adding the first contact. |
| S8 | iOS | Two cards use the **same icon** `waveform.path.ecg` (collection health + collision). | Moot after J2/J3. |
| S9 | Both | "Fiche médicale" status "À compléter" uses the same row style as working features. There's no way for **first responders** to see it (no lock-screen / Medical ID integration). | Product gap: link to iOS Medical ID / Android Emergency info, or show a "Afficher ma fiche" full-screen mode. |
| S10 | Both | Contacts phone validation is **Burkina-centric** (`BurkinaPhoneNumber`, placeholder "+226 00 00 00 00 ou +1…", error "8 chiffres (Burkina)"). A Canadian 10-digit local number ("514 555 1234") is rejected. | Accept local formats for the detected region; normalise to E.164 using region. |

### 2.5 Profil

| # | Platform | Bug | Fix |
|---|---|---|---|
| R1 | Both | Profil is a wall of engineering forms: Odomètre, Fiche technique, Carburant et devise, Calibration par pleins. Each has long footers. | Group into "Mon véhicule" (name, version, consommation) and "Carburant" (auto price, see §3). Move calibration + odometer into "Avancé". |
| R2 | Android | Currency chips show raw ISO codes **XOF / CAD / USD / EUR**. iOS shows "franc CFA (BCEAO) (XOF)". | Hide currency entirely (derived from region, §3). If shown: "FCFA", "$ CA". |
| R3 | Android | The price field is **prefilled with the unverified default** (850 / 1.70) via `remember(settings) { priceText(settings.pricePerLiter) }` (`FuelSections.kt:56`). Tapping "Enregistrer" turns a placeholder into a "user-provided" price, and every cost from then on is based on a number nobody checked. iOS correctly leaves it empty. | Empty field + placeholder hint, like iOS. |
| R4 | iOS | On Android the profile is reached via an icon in the Accueil hero. On iOS it's a toolbar icon on Accueil only. Profile is not reachable from other tabs on either platform. | Fine for now. Consider adding it to every tab's toolbar. |
| R5 | Both | Money formatting uses the ISO code: iOS `.currencyISOCode` → "2 550 XOF"; Android replaces the symbol with the code. The string `format.money.fcfa` ("%@ FCFA") exists but is **unused**. | Burkina users say **FCFA**. Use "2 550 FCFA" and "12,40 $" (fr-CA). |

---

## 3. Gaps blocking automatic locality-based fuel pricing (BF FCFA & CA CAD)

### 3.1 What exists today
- A manual button "Utiliser le prix officiel local" (Profil). It needs a fresh fix ≤ 1 km within 5 s (iOS: 20 × 250 ms polling). Then reverse geocode → `OfficialFuelPriceLookupCoordinator`.
- Canada: Ontario CSV (weekly) for ON, Statistique Canada table 18-10-0001-01 (monthly, by city) for other provinces.
- **Burkina: nothing.** `OfficialFuelPriceLookupRoute.resolve` returns `.unavailable` for any `country != "CA"` (`iOS:Services/BackendAPIClient.swift:17-22`; Android `fuel/OfficialFuelPrice.kt`). `FuelSettings.hasTrustedOfficialEvidence` even hard-requires `currency == .cad`.
- Default settings are `source: .unverifiedDefault`, so `canSnapshotCost == false` and every trip is saved **without a cost**.
- User-entered prices expire after 30 days (`FuelSettings.maximumSnapshotAge`), after which costs silently stop.

### 3.2 Gaps (ordered by impact)

| # | Gap | Consequence | Fix |
|---|---|---|---|
| F1 | **No Burkina price source.** | 100% of BF users get "À renseigner" until they type a price. | Burkina pump prices are **set nationally by the government** (one price per product nationwide, changed by decree a few times a year). Ship an **embedded, versioned national price table** `{country: "BF", product: super/gasoil, price_xof, effective_from, source_label}` in the app bundle **and** serve it from `api.burktech-ia.com/v1/fuel-prices/BF` so it can be updated without a release. Treat it as `officialPublicData` with a `maximumAge` of e.g. 180 days, not 30. Product owner must confirm the current values from the official decree before shipping. |
| F2 | **Currency follows the phone locale, not location.** `SupportedCurrency.preferred(for: Locale.current)`: a Burkinabè phone set to `fr_FR` gets **EUR**; to `en_US`, **USD**. | Wrong currency → the official lookup's `canCommit` mismatch, and costs are shown in € to someone paying FCFA. | Derive currency from the GPS country (BF → XOF, CA → CAD). Fallback order: onboarding country → locale. Remove the currency picker from the default UI. |
| F3 | **Lookup is manual and hidden in Profil.** | Nobody finds it. | **Automatic.** On first location fix after onboarding, and then weekly (CA) / on app open if the table version changed (BF), resolve the region and fetch the price in the background. The user never sees a button unless the automatic fetch fails. |
| F4 | **Cross-border / travel not handled.** Price is a single global `FuelSettings`. A trip in Ontario after a Montréal price is costed with Montréal's price (as long as < 7 days). A BF user in Canada is costed in XOF. | Wrong costs. | Resolve price **per trip at trip end**, from the trip's end-point locality (`TripEndpointLocality` already exists in `FuelPriceGeography.swift`). Keep a small cache `{country, region, locality, fuelType} → quote`. Snapshot the price on the trip (that part is already done). |
| F5 | **30-day expiry on user prices kills costs silently.** | After a month, the cost tile goes back to "À renseigner" with no notification. | For BF (regulated): no expiry; refresh from the table. For a CA user-entered price: keep using it, show "Prix du 2 nov." as a subtle caption, and nudge once. Never silently drop costs. |
| F6 | Fresh-fix requirement (≤ 1 km within 5 s, `timestamp ≥ now-60s`). Indoors this fails → "Localisation précise indisponible". | Region-level pricing doesn't need 1 km accuracy. | Accept the last known location ≤ 24 h old at ≤ 10 km accuracy (the same rules as `PreventionRegion`). For BF, the country alone is enough. |
| F7 | Statistics Canada is **monthly** and covers ~18 cities. Small towns resolve to the province/nearest city. Quebec has no direct government survey in the app. | Coarse but acceptable. Today it's surfaced with heavy caveats. | Show "Prix moyen · Montréal · nov." and nothing else. Consider the Régie de l'énergie (Québec) weekly regional prices as a Québec source (validate licensing). |
| F8 | Fuel grade mismatch: the app has Essence/Diesel/Hybride only. BF pumps sell **super (sans plomb)** and **gasoil**; CA sells **ordinaire / intermédiaire / super** + diesel. Motos in BF also use **mélange 2-temps** (often the same super price). | Wrong product price. | Map: essence → BF super / CA ordinaire by default; allow "Super/Premium" as an advanced option. |
| F9 | **Android shows no cost on Accueil** (A6) and prefills the unverified price (R3). | Parity issues. | Port iOS. |
| F10 | Moto consumption reference: for motos without an official catalogue (most BF motos: Yamaha Crypton/Sirius, Honda, Haojue, KTM/TVS…), the estimate relies on an indicative average. | Estimates are fine. Just don't show "Moyenne indicative du modèle" as a status. | Embed a small moto table (cc class → L/100 km, e.g. 110–125 cc ≈ 2–2.5 L/100 km) and say nothing about it in the UI. |

### 3.3 Target UX: "clean estimated fuel cost"
- **Accueil › Résumé du jour:** tile "Carburant" · **≈ 1 360 FCFA** (or **≈ 4,20 $**). One number, no range, no "sous-total". If the price isn't known yet: hide the tile (don't show "À renseigner").
- **Trip card:** right-aligned "≈ 340 FCFA" under the distance.
- **Trip detail:** "Carburant ≈ 0,4 L · ≈ 340 FCFA" + a closed "Comment c'est calculé ?" disclosure: "Distance 16,2 km × consommation 2,3 L/100 km × prix 850 FCFA/L (prix national, sept. 2026)".
- **Conduite:** "Carburant (30 jours) — ≈ 9,8 L · ≈ 8 300 FCFA".
- **Profil › Carburant:** read-only line "Prix utilisé : 850 FCFA/L · Burkina Faso" with a small "Modifier" for the manual override. The manual price takes precedence until the next regulated price change; then show "Nouveau prix national : 875 FCFA/L — l'utiliser ?".
- **Formatting:** XOF → `"1 360 FCFA"` (0 decimals, narrow no-break space thousands separator). CAD → `"4,20 $"` (fr-CA) / `"$4.20"` (en-CA).

### 3.4 Acceptance tests
1. Fresh install in Ouagadougou, French phone with `fr_FR` locale → after the first trip, Accueil shows cost in **FCFA** with no Profil visit.
2. Fresh install in Montréal → cost in **$** within the first trip; Profil shows "Prix moyen · Montréal".
3. Burkinabè profile driving in Toronto → that trip is costed in CAD with the Ontario price; previous BF trips are unchanged.
4. Airplane mode on first launch in BF → embedded table price is used and the cost is still shown.
5. 31 days without opening Profil → costs still shown (BF); CA shows the last price with a date caption.
6. Android: price field empty by default; "Enregistrer" with an empty field doesn't save 850.

---

## 4. Spec: live weather-adaptive road advice & hazard alerts (Moto vs Voiture)

### 4.1 Principles
- **One card, one message.** Show the single most important condition right now, plus at most one secondary line.
- **Real conditions, not the calendar.** Only say "pluie" if it's raining or forecast within 1 h at the user's location. The seasonal calendar becomes a *fallback* used only when offline, phrased as a season ("Saison des pluies") and never as a current condition.
- **Vehicle-specific.** Every rule has a `moto` and a `voiture` text. Vélo uses the moto text unless overridden.
- **Quiet while driving.** In-trip alerts are a banner + optional voice, never a modal. Max 1 weather alert per condition per trip, plus the existing approach budget (≤ 6/h).
- **No caveats in the UI.** Data provenance goes in a single "ⓘ Source : Météo" line, nowhere else.

### 4.2 Data source
- **iOS:** WeatherKit (`WeatherService.shared.weather(for:including: .current, .minute, .hourly, .alerts)`). Minute forecast is available in Canada. Alerts: Environment and Climate Change Canada (ECCC) alerts via WeatherKit `.weatherAlerts` where available.
- **Android (and the iOS fallback for BF):** a backend proxy `GET /v1/weather?lat=..&lon=..` (rounded to 0.05°, about 5 km, for privacy) that wraps a provider covering West Africa (e.g. Open-Meteo for current/hourly + visibility + wind gusts + dust/aerosol optical depth; ECCC/MeteoAlarm-style alerts for CA). The backend gives one schema to both apps and lets you swap providers. Check provider licensing before commercial use.
- **Refresh:** on app foreground; at trip start; every 15 min during a trip (only if the position moved > 10 km or the condition is active); cache for 30 min. Offline → seasonal fallback.
- **Normalised model** (shared iOS/Android):
```json
{ "observedAt": "...", "precipMmH": 2.4, "precipProb1h": 0.8, "thunder": false,
  "tempC": -3.1, "feelsLikeC": -9, "roadFreezeRisk": true, "snowCmH": 0.6,
  "visibilityM": 800, "dustAOD": 1.2, "windKmh": 28, "gustKmh": 62,
  "alerts": [{ "type": "freezing_rain", "severity": "warning", "until": "..." }],
  "isDaylight": false }
```

### 4.3 Hazard rules (evaluate top to bottom, first match = primary)

| Prio | Hazard | Trigger (any) | Severity | Moto advice | Voiture advice |
|---|---|---|---|---|---|
| 1 | **Orage** | `thunder` OR official thunderstorm alert OR gust ≥ 70 km/h with precip | 🔴 Critique | "Orage : arrêtez-vous à l'abri (station, bâtiment). Pas sous un arbre ni un panneau." | "Orage : ralentissez nettement, feux de croisement, évitez les zones inondables." |
| 2 | **Verglas / pluie verglaçante** | freezing-rain alert OR (temp ≤ 1 °C AND precip > 0) OR (temp ≤ 0 °C AND road wet within the last 3 h) | 🔴 Critique | "Risque de verglas : évitez de rouler. Sinon, aucun freinage brusque, pieds prêts." | "Verglas possible (ponts, viaducs, ombre) : doublez les distances, freinage doux, pas de régulateur." |
| 3 | **Inondation / fortes pluies** | precip ≥ 10 mm/h OR flood alert | 🔴 Critique | "Fortes pluies : ne traversez jamais une zone inondée, les nids-de-poule sont invisibles." | "Fortes pluies : ne vous engagez pas dans l'eau (30 cm suffisent à emporter une voiture)." |
| 4 | **Neige** | snow > 0.2 cm/h OR snow alert | 🟠 Élevée | "Neige : évitez la moto. Si vous roulez, vitesse très réduite, trajectoire droite." | "Neige : pneus d'hiver, distances × 3, accélérations douces." |
| 5 | **Visibilité réduite — brouillard / harmattan / poussière** | visibility < 1 000 m OR dustAOD ≥ 1.0 (BF) | 🟠 Élevée (< 200 m → 🔴) | "Poussière/brouillard : phare allumé, visière fermée ou lunettes, restez visible (gilet)." | "Visibilité faible : feux de croisement (pas de pleins phares), distance accrue, attention aux motos." |
| 6 | **Vent fort** | gust ≥ 50 km/h | 🟠 Élevée | "Rafales : tenez fermement le guidon, attention en doublant les camions et sur les ponts." | "Vent fort : deux mains sur le volant, prudence derrière les camions et les deux-roues qui dévient." |
| 7 | **Pluie** | precip ≥ 0.3 mm/h OR precipProb1h ≥ 70 % | 🟡 Modérée | "Pluie : chaussée glissante (marquages, plaques), freinez plus tôt et en douceur." | "Pluie : allongez la distance, ne projetez pas d'eau sur les deux-roues et piétons." |
| 8 | **Froid extrême** (CA) | feelsLike ≤ −25 °C | 🟡 Modérée | "Froid extrême : gants et cagoule. Les pneus froids adhèrent moins." | "Froid extrême : prévoyez couverture et batterie chargée." |
| 9 | **Chaleur extrême** (BF) | temp ≥ 40 °C | 🟡 Modérée | "Forte chaleur : hydratez-vous, pauses à l'ombre." | "Forte chaleur : vérifiez le liquide de refroidissement et les pneus." |
| 10 | **Nuit** (from `isDaylight`, not the clock) | `!isDaylight` | 🟡 Modérée | "De nuit : gilet ou bandes réfléchissantes, visière propre." | "De nuit : cherchez activement motos et piétons peu éclairés." |
| — | **Clear** | none | 🟢 | "Bonnes conditions. Bonne route !" (single line, no card chrome) | same |

Secondary line: the next-highest hazard, if any, as one short line (e.g. "Aussi : rafales jusqu'à 55 km/h").
Forecast hint: if the primary is clear but a hazard of priority 1–7 is expected within 2 h → "Pluie prévue vers 17 h".

### 4.4 Surfaces

**A. Accueil (pre-trip)** — compact "Conditions" row under the hero (only when severity ≥ Modérée):
```
[icon] Pluie · 14 °C            Modérée
       Chaussée glissante : freinez plus tôt.
```
Tap → Prévention card.

**B. Prévention — "Conditions de route" card** (replaces the Compagnon briefing + "Conseils de route", see P4):
```
Conditions de route                      [Moto]
┌───────────────────────────────────────────┐
│ 🌫  Harmattan · visibilité 600 m   Élevée  │
│ Phare allumé, visière fermée, restez       │
│ visible.                                   │
│ Aussi : vent jusqu'à 45 km/h               │
└───────────────────────────────────────────┘
Alertes vocales en conduite        [toggle]
ⓘ Météo mise à jour à 14:05
```

**C. In-trip alert** (banner on Accueil, plus a notification when backgrounded, plus optional TTS):
- Fire when severity goes **up** to ≥ Élevée during a trip, or at trip start if already ≥ Élevée.
- Banner reuses `CompanionApproachBanner` styling (red for Critique, amber for Élevée). Button "Compris".
- Voice (opt-in, same toggle as zones): ≤ 8 words, e.g. moto "Verglas possible. Freinez en douceur." / voiture "Fortes rafales. Prudence derrière les camions."
- Budget: same condition at most once per trip; global ≤ 6 announcements/h shared with zone cues; nothing below 10 km/h.
- **Combine with zones.** If the user approaches a risk zone *and* a weather hazard is active, use one combined cue: "Zone dangereuse dans 300 m, chaussée mouillée."

**D. Notification (pre-departure, optional, off by default):** a Critique hazard (storm, ice, flood) at the user's usual departure time (learned from trips) → "Verglas annoncé ce matin à Québec. Prudence à moto." Max 1/day.

### 4.5 Implementation notes
- New shared module `RoadConditionsEngine` (iOS `Services/RoadConditionsEngine.swift`, Android `sensors/RoadConditionsEngine.kt`). Input: `WeatherSnapshot`, `VehicleType`, `region`. Output: `{ primary: Hazard?, secondary: Hazard?, forecastHint: String? }`. Pure function, table-driven from a JSON (`viim-road-conditions-v1.json`) holding thresholds + FR copy for moto/voiture. The same file ships on both platforms (parity by construction).
- `RoadCompanionEngine.computeBriefing` becomes the **offline fallback**. Its text must say "Saison des pluies : soyez prudent en cas d'averse", never "pluie".
- Region-specific tuning: BF enables dust/harmattan & heat rules; CA enables freeze/snow/cold rules. Rain, storm, wind, fog and night apply everywhere.
- Night rule replaces the clock-based `night_hours_local` with sunrise/sunset (WeatherKit `sun` events or a local solar calculation, which works offline).
- Remove the pack's `forbidden_phrases_fr` workaround once live data exists. The phrases become allowed *only* when backed by live data.
- Telemetry (local only): which hazard fired, whether it was dismissed. Use it to tune thresholds.
- **Tests:** a table of fixture snapshots → expected primary/secondary for moto and voiture, run on both platforms against the same JSON.

### 4.6 Acceptance criteria
1. Ouagadougou, January, AOD 1.4, visibility 700 m, moto → Prévention shows "Harmattan · visibilité 700 m" with moto text. No "pluie" row anywhere.
2. Ouagadougou, August, no rain → **no** rain advice is shown (today it always is).
3. Montréal, April, 12 °C sunny → **no** winter advice (today `winter_ca` triggers for Nov–Apr).
4. Québec, −2 °C, light rain, voiture, trip in progress → red banner "Verglas possible" + one voice cue (if enabled); no repeat within the trip.
5. Offline → seasonal fallback phrased as a season, no "current" wording; the card shows "ⓘ Météo indisponible" in small grey type.
6. No "Colab", "SAAQ", "SPVM", "DBSCAN", "temps réel" disclaimers appear anywhere in the UI. CI check: grep the strings files and the pack's user-facing fields for a deny-list.

---

## 5. Suggested execution order

1. **Day 1–2 (copy-only, zero risk):** J1–J12 deletions, the §1.2 rewrites, tu→vous, Android "iPhone/trousseau/MapKit" copy, Android wrong error title (S5).
2. **Day 3–4 (bugs):** A7 destructive mode switch (Android), S4 duplicate rows, S6 send-to-all, R3 prefilled price, P1 BF-default when unknown, P7 hard-coded strings, emergency numbers from GPS (S2/S3).
3. **Week 2:** Accueil/Assistance re-ordering (A1, A8, S1); daily summary layout (A5/A6); Conduite cleanup (C2–C7).
4. **Week 2–3:** fuel auto-pricing F1–F6 (BF national table + backend endpoint, currency from GPS, background auto-fetch, per-trip locality).
5. **Week 3–4:** RoadConditionsEngine + weather proxy + Prévention card + in-trip alerts.
6. Add a CI **jargon deny-list check** over `Localizable.strings`, `strings_viim.xml` and the user-facing fields of `viim-prevention-pack-v1.json`: `Kalman|RTS|ZUPT|VSP|6-DOF|DBSCAN|SAAQ|SPVM|KSI|Colab|V-Next|preuve|seuil technique|MapKit|trousseau|iOS` (the last three in Android strings only).
