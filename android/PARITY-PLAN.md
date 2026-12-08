# Plan de parité Android / iOS

Référence : sources du worktree `android/rewrite-parity`, y compris le build 52. La base Android existante est partielle ; aucune ligne ci-dessous n’est considérée terminée sans portage et vérification. Les chemins et classes sont prévisionnels et peuvent être adaptés lors du portage. Les API de plateforme indiquées constituent des équivalences, sans garantir les mêmes possibilités de réveil ou d’exécution en arrière-plan.

Statuts : **fait** = implémenté et vérifié ; **écart assumé** = différence explicitement acceptée ; **restant** = portage ou vérification incomplet.

## Sources applicatives

| Fichier Swift | Équivalent Kotlin prévu (chemin et classe principale) | API Android et écart de plateforme | Statut / raison |
|---|---|---|---|
| `ios/Viim/App/RootTabView.swift` | `android/app/src/main/java/com/yamstack/viim/app/RootTabView.kt` — `RootTabView` | Activity unique, Compose | restant — parité et tests non démontrés |
| `ios/Viim/App/ViimApp.swift` | `android/app/src/main/java/com/yamstack/viim/app/ViimApp.kt` — `ViimApp` | Activity unique, Compose | restant — parité et tests non démontrés |
| `ios/Viim/DesignSystem/ViimCard.swift` | `android/app/src/main/java/com/yamstack/viim/ui/design/ViimCard.kt` — `ViimCard` | Compose Material 3 | restant — parité et tests non démontrés |
| `ios/Viim/DesignSystem/ViimColors.swift` | `android/app/src/main/java/com/yamstack/viim/ui/design/ViimColors.kt` — `ViimColors` | Compose Material 3 | fait — palette iOS portée |
| `ios/Viim/Features/Accueil/AccueilView.swift` | `android/app/src/main/java/com/yamstack/viim/ui/home/AccueilView.kt` — `AccueilView` | Compose, Maps Compose | restant — parité et tests non démontrés |
| `ios/Viim/Features/Assistance/AssistanceView.swift` | `android/app/src/main/java/com/yamstack/viim/ui/assistance/AssistanceView.kt` — `AssistanceView` | Compose, intents téléphone, Maps Compose | restant — parité et tests non démontrés |
| `ios/Viim/Features/Conduite/ConduiteView.swift` | `android/app/src/main/java/com/yamstack/viim/ui/driving/ConduiteView.kt` — `ConduiteView` | Compose, Maps Compose | restant — parité et tests non démontrés |
| `ios/Viim/Features/Prevention/PreventionView.swift` | `android/app/src/main/java/com/yamstack/viim/ui/prevention/PreventionView.kt` — `PreventionView` | Compose | restant — parité et tests non démontrés |
| `ios/Viim/Features/Profil/ProfilView.swift` | `android/app/src/main/java/com/yamstack/viim/ui/profile/ProfilView.kt` — `ProfilView` | Compose, DataStore | restant — parité et tests non démontrés |
| `ios/Viim/Onboarding/OnboardingStore.swift` | `android/app/src/main/java/com/yamstack/viim/onboarding/OnboardingStore.kt` — `OnboardingStore` | DataStore ; contacts en Keystore AES-256-GCM | restant — parité et tests non démontrés |
| `ios/Viim/Onboarding/OnboardingView.swift` | `android/app/src/main/java/com/yamstack/viim/onboarding/OnboardingView.kt` — `OnboardingView` | Compose, DataStore, Keystore | restant — parité et tests non démontrés |
| `ios/Viim/Persistence/ActiveTripJournal.swift` | `android/app/src/main/java/com/yamstack/viim/data/room/ActiveTripJournal.kt` — `ActiveTripJournal` | Room, transactions ; intégration à la capture à réaliser séparément | fait — journal candidat, actif et finalisation portés |
| `ios/Viim/Persistence/FuelFillUpStore.swift` | `android/app/src/main/java/com/yamstack/viim/fuel/FuelFillUpStore.kt` — `FuelFillUpStore` | Room, calibration par pleins complets | restant — parité et tests non démontrés |
| `ios/Viim/Persistence/PersistenceController.swift` | `android/app/src/main/java/com/yamstack/viim/data/PersistenceController.kt` — `PersistenceController` | Room, migrations versionnées et sauvegarde préalable | restant — brouillons et trajets initiaux, migrations 1→2→3 testées ; autres entités et sauvegarde non implémentées |
| `ios/Viim/Persistence/TripStore.swift` | `android/app/src/main/java/com/yamstack/viim/data/room/ViimDatabase.kt` — `TripDao`, `TripScoreVisibility` | Room, transactions et preuve historique | restant — schéma initial et masquage des scores partiels ; persistance complète et agrégats manquants |
| `ios/Viim/Services/BackendAPIClient.swift` | `android/app/src/main/java/com/yamstack/viim/network/BackendAPIClient.kt` — `BackendAPIClient` | OkHttp, kotlinx.serialization ; URL et preuve fournisseur | restant — alertes manuelles portées ; sources de prix et intégration UI manquantes |
| `ios/Viim/Services/BurkinaPhoneNumber.swift` | `android/app/src/main/java/com/yamstack/viim/domain/BurkinaPhoneNumber.kt` — `BurkinaPhoneNumber` | Kotlin/JVM ; normalisation E.164 | fait — normalisation et validation portées et testées |
| `ios/Viim/Services/CarburantContracts.swift` | `android/app/src/main/java/com/yamstack/viim/core/ViimContracts.kt` — `FuelCostState`, `FuelPriceEvidenceKind`, `TripRole`, `CarburantFeatureFlags` | Kotlin/JVM ; arguments de test explicites | écart assumé — pas d’activation des indicateurs expérimentaux par arguments de processus Android |
| `ios/Viim/Services/CollectionHealth.swift` | `android/app/src/main/java/com/yamstack/viim/diagnostics/CollectionHealth.kt` — `CollectionHealth` | journal local borné, sans coordonnées | restant — parité et tests non démontrés |
| `ios/Viim/Services/CollisionDetection.swift` | `android/app/src/main/java/com/yamstack/viim/safety/CollisionDetection.kt` — `CollisionDetection` | SensorManager ; shadow uniquement, indisponible publiquement | restant — parité et tests non démontrés |
| `ios/Viim/Services/CollisionEventIntake.swift` | `android/app/src/main/java/com/yamstack/viim/safety/CollisionEventIntake.kt` — `CollisionEventIntake` | journal local ; aucune alerte automatique | restant — parité et tests non démontrés |
| `ios/Viim/Services/DrivingDynamics.swift` | `android/app/src/main/java/com/yamstack/viim/sensors/DrivingDynamics.kt` — `DrivingDynamics`, `DrivingDynamicsAnalyzer` | calculs GPS Kotlin | restant — dynamique GPS et profil d’altitude portés ; persistance des anciennes traces et cas de test restent à compléter |
| `ios/Viim/Services/FuelPriceGeography.swift` | `android/app/src/main/java/com/yamstack/viim/fuel/FuelPriceGeography.kt` — `FuelPriceGeography` | Geocoder Android ; échec fermé si preuve absente | restant — parité et tests non démontrés |
| `ios/Viim/Services/LocationService.swift` | `android/app/src/main/java/com/yamstack/viim/location/LocationService.kt` — `LocationService` | FusedLocationProvider, service foreground location, permissions et réveil | restant — état de fraîcheur, source Fused et règles de début/fin portés ; enregistrement, permissions UI et reprise non portés |
| `ios/Viim/Services/MaintenanceStore.swift` | `android/app/src/main/java/com/yamstack/viim/maintenance/MaintenanceStore.kt` — `MaintenanceStore` | DataStore ; intégration UI à réaliser séparément | fait — règles et stockage portés |
| `ios/Viim/Services/MedicalVault.swift` | `android/app/src/main/java/com/yamstack/viim/security/SecureVault.kt` — `SecureVault`, `MedicalProfile` | Android Keystore, AES-256-GCM, fichiers no-backup ; la disponibilité après déverrouillage diffère de Keychain | restant — coffre et tests cryptographiques portés ; validation Keystore sur appareil et intégration UI restent à faire |
| `ios/Viim/Services/MotionActivityService.swift` | `android/app/src/main/java/com/yamstack/viim/location/MotionActivityRules.kt` — `MotionActivityRules` | Activity Recognition ; disponibilité dépend de l’appareil | restant — règles et collecte Activity Recognition portées ; intégration et validation appareil manquantes ; confiance Android 0–49 faible, 50–74 moyenne, 75–100 élevée (échelle différente d’iOS) |
| `ios/Viim/Services/NetworkStatusService.swift` | `android/app/src/main/java/com/yamstack/viim/network/NetworkStatusService.kt` — `NetworkStatusService` | ConnectivityManager ; connectivité détectée sans prouver la livraison | restant — surveillance portée avec cycle de vie explicite `close()` ; intégration UI et vérification appareil restent à faire |
| `ios/Viim/Services/ProtectionReadiness.swift` | `android/app/src/main/java/com/yamstack/viim/safety/ProtectionReadiness.kt` — `ProtectionReadinessSnapshot` | états observés, livraison distincte de configuration | restant — évaluation de base portée ; santé de collecte et service observable à intégrer |
| `ios/Viim/Services/PublicVehicleCatalog.swift` | `android/app/src/main/java/com/yamstack/viim/fuel/PublicVehicleCatalog.kt` — `PublicVehicleCatalog` | OkHttp, sources publiques qualifiées | restant — parité et tests non démontrés |
| `ios/Viim/Services/ScoreEngine.swift` | `android/app/src/main/java/com/yamstack/viim/core/TripEngines.kt` — `ScoreEngine` | Kotlin/JVM | restant — vitesse, couverture et dynamique intégrées ; tests iOS de critères et cas limites restent à compléter |
| `ios/Viim/Services/SensorFiltering.swift` | `android/app/src/main/java/com/yamstack/viim/sensors/SensorFiltering.kt` — `SensorFiltering` | Kotlin/JVM ; branchement SensorManager à réaliser séparément | fait — formules iOS portées et testées |
| `ios/Viim/Services/TripManager.swift` | `android/app/src/main/java/com/yamstack/viim/trip/TripManager.kt` — `TripManager` | Room, WorkManager lorsque applicable | restant — parité et tests non démontrés |
| `ios/Viim/Services/TripQualityEngine.swift` | `android/app/src/main/java/com/yamstack/viim/core/TripQualityV4.kt` — `TripQualityV4` | Kotlin/JVM | restant — moteur v4 porté et utilisé par le dépôt provisoire ; tous les cas de test et la télémétrie restent à compléter |
| `ios/Viim/Services/TripRecorder.swift` | `android/app/src/main/java/com/yamstack/viim/trip/TripRecorder.kt` — `TripRecorder` | Room, service foreground | restant — parité et tests non démontrés |
| `ios/Viim/Services/TripReliability.swift` | `android/app/src/main/java/com/yamstack/viim/core/TripDistanceAnalysis.kt` — `TripDistanceCalculator` | Kotlin/JVM ; distance sphérique plutôt que CLLocation | restant — filtre de distance porté ; autres métriques et preuves manquantes |
| `ios/Viim/Services/VehicleFuelCatalog.swift` | `android/app/src/main/java/com/yamstack/viim/fuel/VehicleFuelCatalog.kt` — `VehicleFuelCatalog` | catalogue avec provenance, refus des variantes inconnues | restant — parité et tests non démontrés |
| `ios/Viim/Services/VehiclePhotoCatalog.swift` | `android/app/src/main/java/com/yamstack/viim/vehicle/VehiclePhotoCatalog.kt` — `VehiclePhotoCatalog` | ressources locales, attributions et licences | restant — parité et tests non démontrés |
| `ios/Viim/Services/VehicleType.swift` | `android/app/src/main/java/com/yamstack/viim/core/ViimContracts.kt` — `VehicleType` ; `ui/design/VehicleTypePresentation.kt` | Kotlin, ressources et icônes Material | écart assumé — icônes Material à la place des symboles SF ; valeurs et libellés portés |
| `ios/Viim/Services/ViimDiagnostics.swift` | `android/app/src/main/java/com/yamstack/viim/diagnostics/ViimDiagnostics.kt` — `ViimDiagnostics` | journal local sans coordonnées GPS | restant — parité et tests non démontrés |

## Tests

Chaque fichier est porté avec tous ses cas et valeurs attendues. Les tests de persistance couvrent aussi les migrations Room, les sauvegardes et la récupération. Les tests des API natives nécessitent des doubles, Robolectric ou des tests instrumentés selon le cas.

| Fichier de test Swift | Équivalent Kotlin prévu (chemin et classe) | API Android et écart de plateforme | Statut / raison |
|---|---|---|---|
| `ios/ViimTests/ActiveTripJournalTests.swift` | `android/app/src/test/java/com/yamstack/viim/data/room/ActiveTripJournalTests.kt` — `ActiveTripJournalTests` | JUnit et Robolectric | fait — 3 scénarios iOS portés |
| `ios/ViimTests/AssistanceDiagnosticsTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/AssistanceDiagnosticsTests.kt` — `AssistanceDiagnosticsTests` ; plusieurs classes de tests iOS à porter ; `BurkinaPhoneNumberTests.kt` partiel | JUnit ; Robolectric ou instrumentation si API Android requise | restant — 7 cas téléphone portés ; réseau et assistance non portés |
| `ios/ViimTests/CarburantContractsTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/CarburantContractsTests.kt` — `CarburantContractsTests` | JUnit ; nettoyage testé avec fonction injectée | fait — 7 cas portés |
| `ios/ViimTests/CollectionHealthTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/CollectionHealthTests.kt` — `CollectionHealthTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/CollisionDetectionEngineTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/CollisionDetectionEngineTests.kt` — `CollisionDetectionEngineTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/CollisionEventIntakeTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/CollisionEventIntakeTests.kt` — `CollisionEventIntakeTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/DrivingDynamicsTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/DrivingDynamicsPartialTests.kt` — `DrivingDynamicsPartialTests` | JUnit | restant — seulement une partie des cas iOS est portée |
| `ios/ViimTests/FuelFillUpStoreTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/FuelFillUpStoreTests.kt` — `FuelFillUpStoreTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/FuelPriceGeographyTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/FuelPriceGeographyTests.kt` — `FuelPriceGeographyTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/LocationServiceTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/LocationServiceTests.kt` — `LocationServiceTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/MaintenanceStoreTests.swift` | `android/app/src/test/java/com/yamstack/viim/maintenance/MaintenanceStoreTests.kt` — `MaintenanceStoreTests` | JUnit et Robolectric | fait — 6 cas iOS portés |
| `ios/ViimTests/MotionActivityServiceTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/MotionActivityServiceTests.kt` — `MotionActivityServiceTests` | JUnit | fait — 8 cas métier iOS portés |
| `ios/ViimTests/NetworkStatusServiceTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/NetworkStatusPartialTests.kt` — `NetworkStatusPartialTests` | JUnit | restant — 3 cas réseau portés ; tests de présentation et protection encore absents |
| `ios/ViimTests/ScoreEngineTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/ScoreCoverageTests.kt` — `ScoreCoverageTests` | JUnit | restant — tests de couverture et vitesse partiellement portés ; tests de dynamique manquants |
| `ios/ViimTests/TripManagerTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/TripManagerTests.kt` — `TripManagerTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/TripQualityEngineTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/TripQualityEngineTests.kt` — `TripQualityEngineTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/TripRecorderTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/TripRecorderTests.kt` — `TripRecorderTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/TripReliabilityTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/TripReliabilityTests.kt` — `TripReliabilityTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/TripStoreTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/TripStoreTests.kt` — `TripStoreTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/VehicleFuelCatalogTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/VehicleFuelCatalogTests.kt` — `VehicleFuelCatalogTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |
| `ios/ViimTests/VehiclePhotoCatalogTests.swift` | `android/app/src/test/java/com/yamstack/viim/parity/VehiclePhotoCatalogTests.kt` — `VehiclePhotoCatalogTests` | JUnit ; Robolectric ou instrumentation si API Android requise | restant — cas iOS non portés et non vérifiés |

## Ordre et critères de livraison

1. Domaine et catalogues ; contrats carburant.
2. Room et DataStore ; migrations et récupération vérifiées.
3. Localisation, trajets et qualité ; service foreground et reprises conformes aux limites Android.
4. Capteurs, dynamique et score avec les constantes et versions iOS.
5. Carburant, prix et preuves géographiques ; réseau et synchronisation uniquement si fonctionnels.
6. Coffre chiffré, contacts, collision shadow indisponible, alerte manuelle et consentement explicite.
7. Entretien, diagnostics, écrans, ressources et traductions.

Pour chaque module : porter les cas de test correspondants, exécuter la commande complète demandée et ne déclarer le module terminé qu’après succès. Les scores exigent 80 % de couverture GPS exploitable ; les données historiques brutes restent inchangées. La carte reste dans l’app et indique son indisponibilité sans clé. Les restrictions Android sur les services foreground, le redémarrage et les permissions nécessitent des essais sur appareils réels ; elles ne prouvent pas une collecte continue.

La livraison WhatsApp exige une preuve fournisseur ; un contact enregistré seul ne constitue pas cette preuve. Aucun numéro d’urgence non vérifié ni aucune alerte collision automatique ne doit être inventé.
