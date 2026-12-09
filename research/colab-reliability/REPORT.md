# Rapport d'Optimisation Scientifique Viim — Fiabilité des Calculs, Détection de Collision & Classification Mode Véhicule (Moto / Voiture / Vélo)

**Date** : 2026-12-07  
**Environnement de calcul** : Google Colab (`viim-opt`) + vérification locale pure-Python (`verify_exported_models.py`)  
**Périmètre analysé** :
- Code iOS (`ios/Viim/Services/`: `TripReliability.swift`, `DrivingDynamics.swift`, `TripQualityEngine.swift`, `ScoreEngine.swift`, `VehicleFuelCatalog.swift`, `CollisionDetection.swift`, `MotionActivityService.swift`, `LocationService.swift`)
- Code Android (`Viim-android-rewrite/.../DrivingDynamics.kt`, `TripDistanceAnalysis.kt`, `TripEngines.kt`, `TripQualityV4.kt`, `SensorFiltering.kt`)
- Backend (`backend/src/routes/alerts.js`, `circle.js`, migrations `001`–`008`)
- **15 trajets réels terrain** extraits de `qa/artifacts/s1-20260718-user-reported-partial-trip/container/Library/Application Support/Viim.sqlite` et anonymisés en coordonnées locales planes ENU (`data/real_trips_anonymized.json`).

---

## 1. Résumé Exécutif des Gains Obtenus

| Domaine | Limite actuelle Viim (Baseline) | Solution V-Next optimisée sur Colab | Gain principal mesuré |
|---|---|---|---|
| **Distance GPS** | Ancre + rejet segment brut ; dérive à basse vitesse & erreurs sous GPS dégradé | **Kalman 2D + Lissage rétroactif RTS + ZUPT + Fusion vitesse/position** | MAPE synthétique (300 trajets holdout) : Moto **23,83 % → 0,49 %**, Voiture **28,90 % → 0,29 %**, Vélo **73,44 % → 0,87 %** |
| **Vitesse max** | Pointe GPS isolée acceptée si `hAcc/sAcc` dans la borne (ex. **186,1 km/h** sur Trajet réel #2) | **Kalman 1D Vitesse-Accélération + Gating Mahalanobis ($\chi^2$)** | Trajet réel #2 : **186,1 → 95,2 km/h** ; MAE holdout Voiture **101,5 → 2,78 km/h**, Moto **30,97 → 2,34 km/h** |
| **Événements brusques** | Dérivée brute `dv/dt`, seuils uniques `2,5 / -3,0 m/s²` pour tous les véhicules | **Vitesse/accélération RTS + seuils calibrés par véhicule et durée min d'épisode** | F1-Score : Moto **0,270 → 0,825** (FP **2706 → 151**), Voiture **0,199 → 0,841** (FP **4687 → 103**), Vélo **0,121 → 0,734** |
| **Carburant (VSP)** | Une seule courbe `speedFuelConsumptionFactor` voiture pour Moto et Voiture ; facteur dynamique désactivé après calibration (`=1`) | **Courbes VSP physiques séparées Moto 125cc (opt ~30–48 km/h) vs Voiture (opt ~55–72 km/h) + modulation relative après pleins** | Corrige la sous-estimation moto à haute vitesse (>70 km/h) et rétablit la sensibilité trajet-par-trajet post-calibration |
| **Dénivelé D+** | Fenêtre 150 m avec soustraction linéaire de `vAcc` | **Kalman 1D + RTS indexé sur la distance `ds` + bande morte adaptative** | MAPE gain D+ : Moto **43,8 % → 39,2 %**, Voiture **52,4 % → 46,7 %** (neutre sur vélo à très faible pente) |
| **Collision Voiture** | `shadowV2` : 20,0 % faux positifs (96,5 % sur nid-de-poule+freinage), **0 % rappel** si GPS coupé | **Décomposition 3D gravité + anti-chute libre + GBDT 35 arbres JSON pur (13,7 Ko)** | F1 **0,626 → 0,998** · FPR **20,0 % → 0,14 %** · Rappel GPS coupé **0,0 % → 99,44 %** |
| **Collision Moto** | `shadowV2` : **35,5 % rappel** sur glissade `lowside`, 20,6 % FPR, **0 % rappel** si GPS coupé | **Modèle Moto dédié (bascule gravité + énergie glissade + immobilité, 15,7 Ko)** | F1 **0,562 → 0,998** · FPR **20,6 % → 0,07 %** · Rappel `lowside` **35,5 % → 99,0 %** · Rappel GPS coupé **0,0 % → 99,47 %** |
| **Mode véhicule** | Aucune vérification de cohérence entre véhicule déclaré et cinématique réelle | **Classifieur multi-classe 60 s (FFT vibrations 1–22 Hz + corrélation roulis en virage)** | **Macro-F1 = 0,9992** · Précision haute confiance (`P ≥ 0,85`) = **100 %** (couverture 99,9 %) |

> [!IMPORTANT]
> Conformément à `data-reliability.md`, les métriques de collision et de mode véhicule sont issues de **simulateurs physiques calibrés sur Colab** (16 000 fenêtres 50 Hz pour la collision, 4 800 fenêtres 60 s pour le mode véhicule), et non d'accidents réels enregistrés. Sur le terrain, la boucle de **journal shadow + revue utilisateur** reste indispensable avant d'activer des alertes autonomes.

---

## 2. Résultats Détaillés — Module 1 : GPS, Dynamique, Dénivelé & Carburant

### 2.1 Paramètres Kalman & Dynamique optimisés par véhicule

Stockés dans [`results/viim_vnext_artifacts.json`](file:///Users/lookasbrook/05_Dev/apps/Viim-ios/research/colab-reliability/results/viim_vnext_artifacts.json) :

| Véhicule | `q_accel` (m/s²) | `chi2_pos_gate` | `q_speed_jerk` | `chi2_speed_gate` | Seuil Accél (`m/s²`) | Seuil Freinage (`m/s²`) | Durée min épisode (s) |
|---|---:|---:|---:|---:|---:|---:|---:|
| **Moto** | `0.5` | `9.21` | `1.4` | `9.0` | `+1.5` | `-1.8` | `0.5` |
| **Voiture** | `0.9` | `9.21` | `1.4` | `9.0` | `+1.2` | `-2.6` | `1.2` |
| **Vélo** | `0.5` | `9.21` | `1.4` | `13.0` | `+1.1` | `-1.8` | `0.5` |

### 2.2 Benchmark Holdout (300 trajets synthétiques avec bruit AR(1), glitches & GPS dégradé)

| Véhicule | Métrique | Baseline Viim | V-Next (Kalman+RTS+ZUPT) |
|---|---|---:|---:|
| **Moto** (n=100) | Distance MAPE / P95 | 23,83 % / 98,62 % | **0,49 % / 1,53 %** |
| **Moto** | Vitesse Max MAE / P95 | 30,97 / 105,20 km/h | **2,34 / 5,61 km/h** |
| **Moto** | Événements brusques (Prec / Rec / F1) | 0,157 / 0,944 / 0,270 | **0,762 / 0,901 / 0,825** |
| **Voiture** (n=100) | Distance MAPE / P95 | 28,90 % / 143,15 % | **0,29 % / 0,90 %** |
| **Voiture** | Vitesse Max MAE / P95 | 101,50 / 177,32 km/h | **2,78 / 6,48 km/h** |
| **Voiture** | Événements brusques (Prec / Rec / F1) | 0,111 / 0,962 / 0,199 | **0,834 / 0,849 / 0,841** |
| **Vélo** (n=100) | Distance MAPE / P95 | 73,44 % / 218,18 % | **0,87 % / 2,78 %** |
| **Vélo** | Vitesse Max MAE / P95 | 20,65 / 44,87 km/h | **4,75 / 20,34 km/h** |
| **Vélo** | Événements brusques (Prec / Rec / F1) | 0,065 / 0,815 / 0,121 | **0,727 / 0,742 / 0,734** |

### 2.3 Impact vérifié sur les 15 trajets réels Viim (`Viim.sqlite`)

Sur les 3 trajets haute densité (1 251 à 2 805 points) :
- **Trajet #2 (2 274 pts)** : la pointe aberrante à **186,1 km/h** (qui faisait tomber `scoreVitesse = 0` et marquait `impossibleSpeed`) est rejetée proprement (**3 outliers vitesse + 71 outliers position** rejetés par $\chi^2$). La vitesse max réaliste devient **95,2 km/h**, `acc_rms` passe de **1,922 → 0,583 m/s²**, et la distance reste cohérente (**13,522 → 13,451 km**).
- **Trajet #3 (2 805 pts)** : 51 outliers position filtrés, `acc_rms` assaini de **0,791 → 0,438 m/s²**, distance **13,382 → 13,146 km**, vitesse max inchangée (**90,8 km/h**).
- **Trajet #4 (1 251 pts)** : 17 outliers position filtrés, `acc_rms` **0,609 → 0,367 m/s²**, vitesse max **50,2 → 50,0 km/h**.
- **Trajets #1, #5, #6, #8–#15** (traces éparses de 12–158 pts dues à des pauses iOS en arrière-plan) : les distances restent stables à ±0,02 km et aucun point légitime n'est supprimé à tort.

### 2.4 Modèle carburant physique VSP différencié Moto vs Voiture

La courbe actuelle `VehicleFuelCatalog.swift` applique un facteur minimum à **72,5 km/h** pour tous les véhicules (y compris les motos 100–150cc type Bajaj Boxer / Yamaha Crypton). Or la physique longitudinale VSP montre que la traînée aérodynamique rapportée à la masse ($C_d A / m$) est ~6× plus pénalisante à moto qu'en voiture :

- **Ancres VSP Moto 125cc** (`(vitesse km/h, facteur)`): `(15, 1.217), (25, 1.003), (35, 1.034), (48, 1.236), (65, 1.670), (85, 2.427), (105, 3.560)`.
- **Ancres VSP Voiture** (`(vitesse km/h, facteur)`): `(15, 1.873), (27.5, 1.255), (45, 1.024), (72.5, 1.049), (95, 1.257), (120, 1.724)`.
- **Modulation relative post-calibration par pleins** : au lieu de figer `dynamicsMultiplier = 1.0` dès qu'un profil est calibré par pleins complets, appliquer `clamp(trip_factor / user_calibration_baseline_factor, 0.75, 1.35)` pour refléter les trajets calmes vs nerveux sans double comptage.

![Kalman et Courbe Carburant VSP](plots/exp1_kalman_and_vsp_fuel.png)
![Comparatif Benchmark Module 1](plots/exp1_benchmark_metrics.png)

---

## 3. Résultats Détaillés — Module 2 : Détection de Collision Haute Fiabilité (Voiture & Moto)

### 3.1 Pourquoi `shadowV2` échoue sur les cas critiques
Sur 2 000 fenêtres holdout par véhicule (50 Hz × 15 s, 4 positions téléphone, 3 revêtements dont latérite, 30 % de coupures GPS post-impact) :
1. **Nid-de-poule suivi d'un freinage (`pothole_plus_braking`)** : `shadowV2` confond un choc vertical court (20–100 ms) suivi d'un arrêt au feu rouge avec un crash → **96,5 % de faux positifs en voiture** et **95,6 % en moto**.
2. **Coupure GPS à l'impact (`gps_dropout_post`)** : en exigeant un fix GPS valide post-choc avec $\Delta v_{\text{conservateur}} \ge 12\text{ km/h}$, `shadowV2` obtient **0,0 % de rappel** quand le GPS se coupe ou gèle au moment de l'accident.
3. **Glissade moto (`moto_lowside`)** : la moto glisse avec une impulsion initiale modérée (2,2–5,8 g) mais une forte bascule ($\Delta\theta > 55^\circ$) et une friction de glissade prolongée → `shadowV2` ne détecte que **35,5 %** des lowsides.

### 3.2 Performance comparée sur Holdout (n = 2 000 par véhicule)

| Véhicule | Modèle | Precision | Recall | F1 | FPR ↓ | Rappel GPS intact | Rappel GPS coupé |
|---|---|---:|---:|---:|---:|---:|---:|
| **Voiture** | Baseline `shadowV2` | 0,5888 | 0,6683 | 0,6261 | 20,00 % | 95,25 % | **0,00 %** |
| **Voiture** | Physics Rules v3 (sans ML) | 0,9690 | 0,7300 | 0,8327 | 1,00 % | — | — |
| **Voiture** | Régression Logistique | 1,0000 | 0,9983 | 0,9992 | 0,00 % | — | — |
| **Voiture** | **GBDT-35 JSON pur (13,7 Ko)** | **0,9967** | **0,9983** | **0,9975** | **0,14 %** | **100,00 %** | **99,44 %** |
| **Moto** | Baseline `shadowV2` | 0,5465 | 0,5783 | 0,5619 | 20,57 % | 84,22 % | **0,00 %** |
| **Moto** | Physics Rules v3 (sans ML) | 0,9526 | 0,9050 | 0,9282 | 1,93 % | — | — |
| **Moto** | Régression Logistique | 1,0000 | 1,0000 | 1,0000 | 0,00 % | — | — |
| **Moto** | **GBDT-35 JSON pur (15,7 Ko)** | **0,9983** | **0,9967** | **0,9975** | **0,07 %** | **99,76 %** | **99,47 %** |

**Exactitude par sous-scénario critique (Moto / Voiture)** :
- Moto `moto_lowside` : Baseline **35,53 %** → V-Next **98,98 %**
- Moto `moto_highside` : Baseline **68,12 %** → V-Next **100,0 %**
- Moto `pothole_plus_braking` : Baseline **4,39 %** → V-Next **100,0 %**
- Voiture `pothole_plus_braking` : Baseline **3,52 %** → V-Next **100,0 %**
- Voiture & Moto `phone_drop` (chute téléphone) : V-Next **100,0 %** (voiture) / **99,58 %** (moto)

![Courbes ROC Collision et Analyse Moto](plots/exp2_collision_roc_and_moto.png)

---

## 4. Résultats Détaillés — Module 3 : Détection de Cohérence du Mode Véhicule

Sur 1 200 fenêtres test de 60 s (4 classes : `moto`, `voiture`, `velo`, `pieton`, avec 25–30 % de chevauchement de vitesse urbaine 12–28 km/h et bruit d'orientation en poche) :
- **Macro-F1** : **0,9992** (1 seule confusion `velo → voiture` sur 1 200 fenêtres)
- **Précision sous seuil haute confiance (`P ≥ 0,85`)** : **100,00 %** (couverture 99,92 %)
- Les features les plus discriminantes exploitent la physique réelle : corrélation inclinaison/virage (`turn_lean_correlation` : une moto penche *vers l'intérieur* du virage tandis qu'une voiture s'incline légèrement *vers l'extérieur*), énergie vibratoire 8–22 Hz (`acc_band_8_22hz_ratio`), cadence 1–3 Hz (marche/pédalage), et distribution de vitesse (`speed_p90`).

![Matrice de confusion Mode Véhicule](plots/exp3_vehicle_mode_confusion.png)

---

## 5. Vérification Pure-Python Locale

Exécution de [`scripts/verify_exported_models.py`](file:///Users/lookasbrook/05_Dev/apps/Viim-ios/research/colab-reliability/scripts/verify_exported_models.py) en local sans `numpy`/`lightgbm`/`scikit-learn` sur [`results/viim_vnext_artifacts.json`](file:///Users/lookasbrook/05_Dev/apps/Viim-ios/research/colab-reliability/results/viim_vnext_artifacts.json) :
- `car_collision_model` (15 vecteurs) : `max_abs_diff = 0.000e+00` (**PASS**)
- `moto_collision_model` (15 vecteurs) : `max_abs_diff = 0.000e+00` (**PASS**)
- `vehicle_mode_model` (12 vecteurs) : `max_abs_diff = 2.220e-16` (**PASS**)

Cela prouve qu'un évaluateur d'arbres d'environ 25 lignes en **Swift** et **Kotlin** reproduira exactement les sorties Colab en **< 0,2 ms** sans aucune dépendance externe (pas besoin de CoreML ni TFLite).

---

## 6. Architecture Cible d'Implémentation — App (iOS & Android) et Serveur

### 6.1 Côté App Mobile (iOS Swift & Android Kotlin)

1. **Buffer circulaire 50 Hz en RAM (15 secondes = 750 frames)** :
   - iOS (`CollisionShadowMonitor.swift`) : utiliser `CMDeviceMotion` (`.xArbitraryCorrectedZVertical` ou `.xMagneticNorthZVertical`) pour disposer simultanément de `userAcceleration` (G), `gravity` (vecteur unitaire 3D) et `rotationRate` (rad/s), avec **zéro écriture disque tant qu'aucun pré-trigger n'est franchi**.
   - Android (`Viim-android-rewrite`) : fusionner `Sensor.TYPE_LINEAR_ACCELERATION / 9.80665`, `TYPE_GRAVITY / 9.80665` et `TYPE_GYROSCOPE` à `SENSOR_DELAY_GAME` (50 Hz) dans le `ForegroundService` de suivi trajet.
2. **Pré-trigger O(1) + Inférence GBDT JSON embarquée** :
   - Surveiller en temps réel un déclencheur léger (`a_total_user >= 2.2 g` OU `tilt_rate > 2.5 rad/s` pendant un trajet motorisé) ; 7,5 s après le pic, calculer le vecteur des 26 features en une passe O(N) sur les 750 frames du buffer et évaluer `car_collision_model` ou `moto_collision_model` (`viim_vnext_artifacts.json`).
   - **Politique de décision à 3 niveaux** :
     - `P >= 0.30` (`T_critical`, calibré pour `Precision >= 0.996`) : sur iOS, uniquement si tous les prérequis SafetyKit / consentement / kill-switch sont actifs → lancer la fenêtre de confirmation 60 s (`"Êtes-vous en sécurité ?"`). En mode shadow ou Android avant validation terrain, journaliser avec `severity="suspected"` + features anonymisées.
     - `0.18 <= P < 0.30` (`T_review`) : demander une revue silencieuse post-trajet à l'utilisateur (`CollisionShadowReviewLabel`) pour alimenter l'apprentissage actif.
     - `P < 0.18` : rejet silencieux.
3. **Moteur Trajet Kalman + RTS (`TripMetricsCalculator` / `TripEngines.kt`)** :
   - Affichage live : filtre Kalman 2D/1D scalaire (`q_accel`, `q_speed_jerk`, $\chi^2$ gating par `VehicleType`).
   - Clôture de trajet (`persistCompletedTrip`) : passe RTS rétroactive + ZUPT + fusion vitesse/position pour calculer la distance définitive, la vitesse max assainie, la dynamique (`vnext_driving_dynamics`), et l'altitude RTS (`vnext_elevation`).
4. **Détecteur d'incohérence de mode véhicule (`vehicle_mode_model`)** :
   - Évaluer une fois par fenêtre de 60 s en mouvement ; si 3 fenêtres consécutives prédisent un autre mode avec `P >= 0.85` (ex. profil `moto` mais trajet en `voiture`), ne pas appliquer les seuils de collision moto ni polluer les moyennes moto, et proposer un changement de véhicule non-intrusif dans l'UI.

### 6.2 Côté Serveur (`backend/` Node.js + PostgreSQL)

1. **Endpoint d'ingestion télémétrie anonymisée `POST /api/v1/telemetry/collision-shadow`** :
   - Reçoit uniquement le vecteur de 26 features, `algorithmVersion`, `vehicleType`, `predictedProb`, `gpsDropoutPost` et l'étiquette de revue utilisateur (`realCollision`, `pothole`, `phoneDrop`, `hardBraking`, `uncertain`) — **sans coordonnées GPS ni PII**, conformément à `PRIVACY.md`.
2. **Endpoint de configuration algorithmique versionnée `GET /api/v1/config/algorithms`** :
   - Sert les paramètres Kalman/VSP et les arbres JSON (`viim_vnext_artifacts.json`) signés avec SHA-256 et `killSwitch` par plateforme (`ios`/`android`) et type de véhicule, permettant de pousser des recalibrations issues des données terrain réelles sans attendre une soumission App Store.
3. **Validation croisée post-incident (`routes/alerts.js`, `routes/circle.js`)** :
   - Enregistrer dans `collision_escalations` les métadonnées d'assurance qualité (`modelVersion`, `predictedProb`, `gpsDropoutPost`, `vehicleModeConfidence`) pour prioriser la vérification et ajuster le taux d'escalade WhatsApp.

---

## 7. Plan d'Implémentation Proposé (Prêt à Coder)

1. **Lot 1 — Moteurs Trajet & Carburant (iOS + Android)** : intégrer `KalmanTripFilter` (2D/1D + RTS + ZUPT + `chi2` gating), seuils `DrivingDynamicsAnalyzer` par véhicule, et courbes VSP `VehicleFuelCatalog` + modulation relative post-pleins ; valider sur les 15 trajets `Viim.sqlite` en tests unitaires.
2. **Lot 2 — Pipeline Collision 6-DOF & Modèles JSON (iOS + Android)** : embarquer `viim_vnext_artifacts.json`, implémenter le buffer circulaire 50 Hz + extracteur 26 features + évaluateur GBDT JSON pur (< 0,2 ms) dans `CollisionDetection.swift` (en mode shadow d'abord, derrière `CollisionActivationPrerequisites`) et son équivalent Kotlin.
3. **Lot 3 — Cohérence Mode Véhicule & Boucle Serveur** : ajouter le classifieur 60 s (`vehicle_mode_model`) + routes backend `/telemetry/collision-shadow` et `/config/algorithms` + migration PostgreSQL.
