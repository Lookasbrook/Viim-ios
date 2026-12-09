# Refonte premium de Viim (iOS + Android) — v2 après critique Codex, 9 décembre 2026

Référence : parcours de l'app Assurances Banque Nationale (BN) sur l'iPhone, captures dans
`~/Documents/Viim-reference-assurance` (hors dépôt). Demande utilisateur : Viim aussi soignée et fluide,
**exigence explicite de l'utilisateur, non négociable** : chaque fonction d'écran de BN pertinente pour Viim a une
couverture Viim (sans doublon). Cette exigence fixe la **couverture fonctionnelle**, pas la conception : architecture,
ordre, regroupements, parcours et textes sont dérivés des tâches Viim (§3), et le contrôle de ressemblance (§4) est un
critère bloquant de livraison. Sans copier identité, illustrations, mise en page ni formulations ; public large à Ouagadougou (moto d'abord) et au Canada ; supprimer le
symbole de localisation jugé intrusif.

Critique Codex v1 : `qa-reports/takeover-20261209/codex-plan-critique.md`. Les 12 corrections sont intégrées ci-dessous.

## 0. Contraintes non négociables

- Collision : reste `unavailable`, aucune alerte automatique.
- Consentement des contacts obligatoire, aucun numéro d'urgence inventé, pas de coordonnées GPS dans les diagnostics.
- Aucune donnée ni **interprétation** inventée : un libellé ne promet pas plus que ce que la valeur mesure.
- Pas de comparaison « aux autres conducteurs ».
- QA : jamais de bouton qui envoie un vrai message.

## 1. Collecte de localisation discrète (étape 1, iOS d'abord, Android étudié séparément)

### Constat instrumenté (journal Viim de l'iPhone, 9 déc.)
- L'indicateur système `BackgroundLocation` s'affiche ; un appui ouvre Viim.
- Séquence observée : `motion.phase movementDetected` → `motion.triggerLocationMonitoring` → `location.start active`
  à 22:17:22 alors que le téléphone était posé/manipulé ; arrêt seulement à 22:37:45 (`idleFailsafe.stop`), soit ~20 min de
  GPS continu sans trajet.
- Causes : (a) `MotionActivityService.phase(for:vehicleType:)` classe en `movementDetected` toute activité non
  « marche/course » de confiance moyenne, y compris « inconnue » (cas moto, voiture, vélo) : une simple manipulation
  du téléphone suffit ; `ViimApp` lance alors `startMonitoring()` (continu, arrière-plan autorisé, pauses désactivées).
  (b) Le garde-fou d'arrêt est un `DispatchWorkItem` de 180 s qui ne s'exécute pas pendant la suspension.
  Autres appelants de `startMonitoring()` à auditer : `ViimApp.swift:512` (repli Core Motion indisponible au premier plan),
  `LocationService.swift:1502/1546/1576`, `CollisionDetection.swift:1633`. Chacun reçoit une raison journalisée.

### Machine à états explicite et persistée
`repos → vérification → trajet actif → arrêt candidat → repos`, état + horodatages stockés dans le journal actif existant
(`ActiveTripJournal`), reconstitués de façon idempotente à la relance.

- **Repos** : pas de mises à jour continues. Changements significatifs + région de départ (créée seulement à partir d'un
  point récent ≤ 2 min et précis ≤ 100 m, réarmée après chaque arrêt et à la relance). Core Motion = indice quand le
  processus tourne, jamais seul mécanisme de réveil. Au premier plan : `requestLocation()` ponctuel **étiqueté**
  (`oneShotPurpose = .context`) ; `didUpdateLocations` route par étiquette pour qu'une mise à jour contexte (météo, prix)
  ne soit jamais prise pour un départ ni l'inverse.
- **Vérification** (bornée, 120 s) : déclenchée par sortie de région, changement significatif, **ou** activité Core Motion
  `automotive`/`cycling` de confiance moyenne/haute (l'activité « inconnue » ne suffit plus seule ; pour la moto, une
  activité inconnue **suivie** d'un changement significatif/sortie de région suffit). Le GPS tourne pendant cette phase
  sans exiger de vitesse au premier point ; points anciens (> 10 s) ou imprécis (> 65 m) filtrés ; confirmation par
  plusieurs observations (règle existante 10 km/h soutenus) ; premiers points conservés dans le trajet.
  Non confirmé à l'échéance → retour au repos (évaluée à chaque livraison, à la reprise et à la relance, pas seulement par minuterie).
- **Trajet actif** : comportement actuel (journal durable, arrière-plan autorisé).
- **Arrêt candidat** : immobilité évaluée sur observations valides + Core Motion `stationary` + durée ; arrêts ambigus
  (feu, embouteillage) préservés par les règles existantes (`shouldDeferIdleStop`). Les minuteries aident tant que le
  processus tourne mais ne sont jamais la seule garantie ; aucune promesse d'arrêt à durée exacte.
- `pausesLocationUpdatesAutomatically` : **non changé** dans cette refonte (le callback actuel relance immédiatement ;
  l'étudier séparément avec tests terrain).
- `showsBackgroundLocationIndicator = false`, aucune `CLBackgroundActivitySession` (déjà le cas).

### Objectifs mesurables (pas de promesse sur l'indicateur système)
- Nouveau compteur journalisé : secondes de GPS continu hors trajet confirmé (`location.continuous.offTrip`), par jour.
  Cible : 0 s hors phases de vérification ; vérifications ≤ 120 s chacune.
- Énergie : mesure avant/après sur l'iPhone et le Pixel, 2 h au repos (écran éteint, Wi-Fi, app en arrière-plan,
  après une manipulation) : % batterie consommé et part de Viim dans Réglages → Batterie (iOS) / `dumpsys batterystats`
  (Android). Cible : Viim < 1 % de la batterie sur 2 h au repos.
  En trajet : même parcours aller-retour de 30 min, refait avant/après, même téléphone chargé > 80 %, luminosité et
  réseau identiques, écran éteint, mode économie désactivé ; mesure = % batterie consommé (début/fin) + part Viim
  (Réglages → Batterie / `dumpsys batterystats --charged com.yamstack.viim`). Cible : écart ≤ 10 % entre avant et après.
  À faire par l'utilisateur ; « non vérifié » tant que non fait.
- Mesure sur l'iPhone : captures de la barre d'état à 30 s / 5 min après manipulation de l'app au repos, avant/après.
- Limites dites dans l'app (Réglages → Suivi des trajets) et au rapport : iOS peut afficher un indicateur pendant un vrai
  trajet ; début de trajet possiblement tardif ou trajet très court manqué ; fermeture forcée par l'utilisateur, actualisation
  en arrière-plan désactivée, précision réduite et « Lorsque l'app est active » dégradent la détection.
- Campagne terrain avant/après, **iOS et Android**, mêmes scénarios : voiture, moto, trajet court (< 2 km),
  stationnement long, embouteillage ; plus 3 cas de vie de l'app : suspension, terminaison par le système (ne peut pas
  être simulée honnêtement par `devicectl process terminate` ni `am kill`, qui ne reproduisent pas une éviction
  système : observée en conditions réelles, en ouvrant plusieurs apps lourdes après mise en arrière-plan de Viim, puis
  confirmée par `app.launch` en arrière-plan dans le journal iOS et `ApplicationExitInfo` REASON_LOW_MEMORY sur Android,
  avant le trajet ; à vérifier sur **les deux plateformes**), fermeture forcée par l'utilisateur (attendu : pas de
  relance garantie, documenté). Indicateurs : trajets détectés / attendus, retard de départ (s), secondes GPS hors trajet.
  À faire par l'utilisateur sur le terrain ; le rapport marque chaque cas « non vérifié » tant qu'il n'est pas fait.
- Tests unitaires : premier plan au repos n'appelle pas `startUpdatingLocation` ; activité inconnue seule → pas de GPS ;
  sortie de région → vérification ; vérification non confirmée → repos après 120 s via horloge injectée ; mise à jour
  `requestLocation` contexte n'ouvre pas de trajet ; relance restaure l'état.

### Android
Étude séparée, non conditionnée à iOS : le code utilise des mises à jour d'activité périodiques
(`location/MotionActivityService.kt`), pas la Transition API. Dans cette refonte : vérifier sur le Pixel quand le service
au premier plan tourne (journal + notification), garantir qu'il ne tourne pas au repos, notification `IMPORTANCE_LOW`.
Migration éventuelle vers la Transition API = projet séparé avec matrice de versions.

## 2. Contrat des données (étape 2, avant tout nouvel écran)

| Indicateur | Libellé Viim | Définition / éligibilité | Indisponible si |
|---|---|---|---|
| Vitesse | « Score vitesse estimé » /100, sous-titre « durée et ampleur au-dessus du seuil Viim » ; jamais « aucun dépassement » ni « temps sous le seuil » | `scoreVitesse` vs **seuil technique déclaré** du véhicule (80 moto, 100 voiture, 35 vélo + tolérance), jamais présenté comme limite légale ; texte « Viim ne connaît pas les limitations de chaque route » | couverture temporelle insuffisante |
| Douceur | « Variations de vitesse » (score estimé) | `scoreFluidite` ; méthode et limites (qualité trace, téléphone) dans « Méthode de calcul » | score nil |
| Carburant | « Consommation estimée » | `fuelLiters` + bornes, profil, prix sourcé ; jamais « économisé » | profil ou prix absent |
| Écoconduite | **retiré** comme carte séparée (doublon carburant) ; reste une ligne dans la page carburant | — | — |
| Vigilance | **retirée** (scoreVigilance est nil, rien n'est mesuré) | — | — |
| Comparaison | « par rapport à vos 30 jours précédents » | par indicateur (vitesse, variations, L/100 km estimé) : moyenne des trajets éligibles **pondérée par la distance**, fenêtre A = [J-30, J[, fenêtre B = [J-60, J-30[, même véhicule, rôle conducteur, même version de formule (`scoreFormulaVersion` / `fuelFormulaVersion`), ≥ 5 trajets et ≥ 20 km par fenêtre ; écart affiché en points (scores) ou en % (L/100 km), « stable » si |écart| < 3 points ou < 5 % | sinon « Pas encore assez de trajets » |
| Lieux | ville départ/arrivée | géocodage inverse des premier/dernier points du trajet (pas la localité de prix), cache local, uniquement sur l'appareil | « Lieu indisponible » hors ligne/échec |

Les libellés trompeurs existants (ex. « Prudence », « Vigilance ») sont corrigés avant toute refonte visuelle.
Les passagers/transport sont exclus des agrégats (règle existante conservée) et affichés « Exclu de vos chiffres ».

## 3. Écrans (étapes 3 à 5) : partir des tâches Viim, pas d'une matrice BN

Tâches prioritaires d'un conducteur à Ouaga : « Mon trajet est-il enregistré ? », « Combien j'ai dépensé en carburant ? »,
« Qu'est-ce que je peux améliorer ? », « Qui j'appelle si ça va mal ? », « Où c'est dangereux ? ».

- **Accueil** : salutation + statut de l'enregistrement (prêt / en trajet / à régler), dépense carburant estimée de la
  semaine, dernier trajet, alerte du jour (météo/zone avec source). Pas de raccourcis « assurance ».
- **Votre conduite** : 30 derniers jours en une phrase, 2 indicateurs (seuil de vitesse, variations de vitesse) +
  consommation estimée, chacun ouvre une page détail : anneau Viim (pas de barre dégradée BN), phrase, conseil moto/voiture,
  lien « Méthode de calcul » (page unique partagée, sources et limites).
- **Astuces d'enregistrement** : 4 cartes propres à Viim (batterie et chaleur, mode économie d'énergie, téléphone fixé/
  dans la poche, corriger conducteur/passager), formulées par Viim.
- **Mes trajets** : filtre « Conducteur / Passager et transport », totaux 30 j, lignes avec tracé dessiné (Path, pas MapKit
  dans la liste), lieux, durée, 2 repères (seuil vitesse, variations) en pastilles ; « Un trajet manque ? » ouvre une **aide
  locale** : vérifications automatiques des réglages (autorisation Toujours, actualisation, économie d'énergie, précision) +
  causes possibles ; rien n'est stocké ni envoyé.
- **Détail trajet** : carte, lieux, durée, distance, repères, consommation estimée, rôle modifiable (existant), « Ce trajet est faux ? » (même aide locale + suppression existante).
- **Assistance** : numéros sourcés (existant), position et partage avec consentement (existant), contacts, fiche médicale,
  **Guide accident hors ligne** (étapes courtes, sourcées par pays, « ne remplace pas un formulaire officiel »), collision
  « indisponible » expliquée.
- **Prévention** : zones avec source (existant), météo, **Entretien** (rappels via `MaintenanceStore` existant).
- **Profil / Réglages** : véhicule, carburant, notifications, Suivi des trajets (explication + limites §1), confidentialité, à propos/version.

**Hors périmètre de cette refonte** (projets séparés, chacun avec conception sécurité) : Mes papiers (coffre de documents),
constat amiable, verrouillage biométrique, remorquage, réclamation, envoi de « trajet manquant ».

## 4. Identité visuelle propre

- Palette Viim existante (sable, indigo, vert, ocre) ; aucun bleu/rouge BN dominant.
- Motif « route latérite » en pointillés ; suppression de la scène montagne/drapeau héritée.
- Anneaux et pastilles Viim ; pas de jauge demi-cercle, pas de barre Faible→Élevée, pas d'illustrations BN.
- Animations : apparition décalée courte, anneaux remplis une fois, transitions natives ; `reduceMotion` respecté.
- Vouvoiement, phrases courtes.
- **Contrôle de ressemblance avant livraison** : planche côte à côte BN / Viim par écran, revue Codex dédiée (structure,
  ordre, regroupements, formulations) ; tout écart jugé trop proche est corrigé avant installation.

## 5. Fluidité : mesurer puis optimiser

- Base : 100 trajets de test, temps d'ouverture de Votre conduite / Mes trajets et défilement (signposts iOS, journal Android).
- Optimisations choisies après mesure (agrégats hors thread principal mis en cache, listes paresseuses, tracés simplifiés
  pour les miniatures seulement ; la carte de détail garde la précision).

## 6. Ordre

1. Localisation iOS (machine à états, tests, journal), installation, mesure sur l'iPhone. Android : vérification du service au repos.
2. Contrat des données + correction des libellés existants (iOS + Android).
3. Votre conduite + pages détail + Méthode de calcul + astuces.
4. Mes trajets + détail + aide trajet manquant.
5. Accueil, Assistance (guide accident), Prévention (entretien), Réglages.
6. Contrôle de ressemblance, mesure de fluidité, QA Codex, tests, installation iPhone + Pixel.

Chaque étape : tests verts, commit, contraintes §0 vérifiées.
