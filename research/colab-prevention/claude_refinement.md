# Revue sécurité routière des résultats Colab — Prévention Viim

Date : 2026-12-09
Entrées : `results/colab_traffic_metrics.json`, `results/colab_prevention_pack_draft.json`,
scripts `run_colab_prevention_analysis.py` / `refine_colab_metrics.py`, règles de `../../data-reliability.md`.
Sortie associée : `results/claude_curated_pack.json`.

## Verdict en une phrase

Le brouillon Colab est une **base utilisable pour des conseils statiques sur zones historiques**.
Il contient toutefois des erreurs de calcul (Toronto « fatal », SAAQ « mortel ») et une simulation de geofence qui ne prouve rien.
Aucun chiffre ne doit passer dans l'UI sans les corrections et les libellés ci-dessous.

---

## 1. Règles d'honnêteté (héritées de data-reliability.md)

Le tableau de fiabilité dit déjà : *« Conseils Prevention 7/10 — Les contenus statiques sont présentés comme conseils, jamais comme météo ou état routier en temps réel. »*
Le pack curé applique ces règles sans exception :

1. **Pas de temps réel.** Les zones sont des cumuls **historiques pluriannuels**. Aucun texte ne dit « en ce moment », « trafic », « bouchon », « accident signalé » ou « danger immédiat ».
2. **Les contextes viennent du calendrier, pas de capteurs.**
   - `night` : heure locale ou soleil.
   - `winter_ca` : mois de nov. à avr.
   - `rainy_bf` : mois de juin à sept.
   - `harmattan_bf` : mois de déc. à fév.

   L'app ne dit jamais « il pleut », « la route est glacée » ou « visibilité réduite actuellement ». Elle dit « saison des pluies » ou « période d'harmattan ».
3. **Pas de chiffre sans source et sans dénominateur.** Les ratios moto/voiture sont **par collision déclarée**, pas par km parcouru. Ils ne doivent pas être formulés comme « 9× plus de risque de mourir à moto ».
4. **Région Prévention** : le pack n'est activé que si la règle existante est respectée (précision ≤ 10 km, âge ≤ 15 min). Sinon : « Région inconnue », aucun cue vocal.
5. **Le score vitesse et les alertes ne prouvent pas une infraction** à une limitation légale. Les cues ne mentionnent jamais de limite chiffrée.
6. **Les sources burkinabè non archivées restent `a_verifier`.** C'est le même principe fail-closed que pour la SONABHY : on ne présente pas comme officiel un classement dont le document n'est pas archivé dans le dépôt.

---

## 2. Critique par jeu de données

### 2.1 Montréal — SPVM (218 261 collisions géocodées)

| Constat | Valeur | Avis |
|---|---|---|
| Part grave/mortel, moto | 4,25 % (4 256 collisions) | Fiable comme proportion **parmi les collisions déclarées** |
| Part grave/mortel, voiture seule | 0,79 % (200 164) | Idem |
| **Ratio 5,37×** | | **Retenu**, avec le libellé « gravité par collision déclarée » |
| Nuit (codes 3-4) vs jour clair (code 1) | 1,354 % vs 0,822 % → **×1,65** | Retenu |

Réserves :
- Le dénominateur voiture contient beaucoup de collisions matérielles mineures. Les collisions moto bénignes sont, elles, sous-déclarées. Le ratio est donc **probablement surestimé** comme mesure du risque individuel. Il reste juste comme mesure de la **gravité quand ça arrive**.
- Le `night_severity_multiplier = 1.45` du `risk_model` est **codé en dur** dans le script. Il n'est pas dérivé : la donnée Montréal donne 1,65. Je conserve la valeur dans le pack, car on m'a demandé de ne pas toucher au `risk_model`, mais elle ne doit pas être affichée comme un résultat.
- **Cluster n°1, Sherbrooke / De La Montagne : 1 128 collisions**, soit près de 3× le cluster n°2. C'est plausible au centre-ville, mais c'est aussi la signature typique d'un **point de géocodage par défaut**. À vérifier avant de lui donner le rang « critique ».
- Deux paires de titres en double (« Sherbrooke » ×2, « Jean Talon » ×2). Le pack curé les distingue par secteur.

### 2.2 Toronto — KSI (7 699 événements uniques)

- **Bug confirmé :** `moto_fatal_rate_within_ksi = 99,89 %` et `car = 99,87 %` sont faux.
  - Cause : `acclass.str.contains("fatal")` est aussi vrai pour **« Non-Fatal Injury »**.
  - Conséquence 1 : tous les événements KSI deviennent « mortels ».
  - Conséquence 2 : les clusters affichent `fatal == total` (53/53, 31/31…).
  - Correctif : `acclass.str.strip().str.lower() == "fatal"`.
  - Le pack curé **n'affiche aucun décompte de décès Toronto**. Il dit seulement « collisions KSI (tués ou blessés graves) ».
- **Courbes horaires Toronto vides** (24 zéros). `accdate` ne contient pas l'heure (elle est dans une colonne `TIME` séparée) et le filtre `dt.hour != 0` élimine donc tout. Les courbes `hourly_risk_*` reposent en réalité sur Montréal, plus SAAQ dans le meilleur des cas.
- **Part sombre/crépuscule = 42,2 %.** Le signal est fort, mais il n'a **pas de dénominateur d'exposition** (quelle part du trafic roule de nuit ?). Formulation honnête : « 42 % des collisions graves à Toronto se sont produites de nuit ou au crépuscule ». Ne pas écrire « la nuit est 2× plus dangereuse ».
- **Agressivité 41,6 % / feu rouge 6,2 %.** Agrégés avec `any` sur les personnes impliquées, c'est un facteur codé par la police au niveau de la collision. C'est utilisable pour le ton des conseils (distances, patience), pas comme chiffre d'UI.
- **Surface hivernale 2,08 % des KSI.** Cela ne veut **pas** dire que l'hiver est sûr. Les collisions d'hiver sont plus nombreuses mais en moyenne moins graves à basse vitesse, et Toronto déneige vite.
- Les clusters Toronto sont petits (14 à 53 événements sur de nombreuses années). Ils sont acceptables pour une alerte statique douce, mais le classement fin entre eux n'est pas significatif.

### 2.3 Québec — SAAQ 2022 (108 186 collisions)

- **Le 9,67× n'est pas un ratio de mortalité.**
  - `GRAVITE` vaut « Mortel ou grave » en une seule modalité. `saaq_fat` (regex `mortel`) et `saaq_sev` donnent donc le même ensemble : `moto_fatal_rate == moto_severe_or_fatal_rate == 0,09645`.
  - Le champ `moto_to_car_fatality_ratio` est **mal nommé**. Libellé correct : « part de collisions mortelles **ou** graves ».
- Ratio retenu : **9,67× pour la gravité (grave ou mortel) par collision déclarée, moto vs voiture**. Il est plus élevé qu'à Montréal (5,37×), ce qui est cohérent : routes rurales plus rapides dans les données provinciales. Le pack ne retient pas 9,67 comme multiplicateur d'alerte (voir §4).
- `monthly_moto` et les heures SAAQ sont **à zéro** dans les métriques. Le parsing a échoué en partie ; la saisonnalité moto SAAQ est inexploitable.
- `monthly_total` est utilisable : novembre (10 628) et janvier (10 467) sont au-dessus d'avril (7 130). On voit **+49 % de collisions déclarées toutes gravités** entre le creux d'avril et le pic de novembre. C'est un argument pour le briefing `winter_ca`, au niveau de la fréquence et non de la gravité.
- **Les 4 zones de la ville de Québec ne viennent pas de la SAAQ.** Le fichier exploité n'a pas de coordonnées précises (seulement la région, `REG_ADM`). Ces zones sont des choix OSM d'échangeurs ou d'artères. Leur source est corrigée et leur statut passe à `a_verifier`.

### 2.4 Burkina Faso — ONASER / BNSP (18 zones)

- **Aucune donnée chiffrée burkinabè** n'a été analysée dans le Colab. Les 18 zones viennent de libellés « ONASER — Axe classé zone n°X » sans document archivé (pas d'URL, pas de date, pas de PDF dans le dépôt).
  - Statut : `a_verifier`.
  - Le texte affiché doit dire « axe signalé comme accidentogène », pas « classé n°1 par l'ONASER ».
  - Le rang est conservé dans les données mais ne doit pas s'afficher tant que la source n'est pas archivée.
- Problèmes de résolution OSM à corriger avant publication :
  - `bf_ouaga_jeunesse` est résolu en `highway/residential`, à environ 700 m de `bf_ouaga_echangeur_est` : risque de doublon ou de chevauchement.
  - `bf_ouaga_insurrection` est résolu sur « Boulevard Charles de Gaulle ». C'est vraisemblablement l'ancien nom du même axe, mais c'est à confirmer.
  - `bf_ouaga_tansoba` s'intitule « Ceinture Est » alors que la coordonnée est à l'**ouest** (Gounghin). Le titre est corrigé.
  - `bf_ouaga_patte_doie` est résolu sur le centroïde du quartier, pas sur l'échangeur. `nations_unies` et `echangeur_nord` sont résolus sur des **arrêts de bus**.
  - Les traversées RN (Sabou, Boromo, Houndé, Koudougou, Ziniaré) sont des **centroïdes de localité** : le rayon de 450 à 550 m peut tomber hors de la RN.
- Le contexte BF justifie tout de même des conseils forts pour les deux-roues : forte part de motos dans le trafic urbain, poids lourds sur la RN1, et pluie ou poussière en saison. Les conseils restent génériques et prudents, sans chiffre inventé.

---

## 3. Paramètres de geofence anti-fatigue

Politique du brouillon, conservée telle quelle :

| Paramètre | Valeur |
|---|---|
| Vitesse minimale de déclenchement | 12 km/h |
| Anticipation | 15 s |
| Rapprochement minimal | ≥ 3 m |
| Écart de cap maximal | ≤ 60° |
| Cooldown | 1 200 s |
| Durée d'affichage maximale | 20 s |

**La simulation ne valide rien.** `recall = 1,0` et `FP = 0,0` pour **les quatre** valeurs d'anticipation, parce que :
- les approches sont des lignes droites de 900 m vers le centre, sans bruit GPS ;
- la route parallèle est à **650 m**, au-delà de tout rayon possible (95 km/h × 18 s ≈ 475 m) ;
- les véhicules garés roulent à moins de 5 km/h, sous le seuil de 12 km/h.

Les vrais faux positifs viendraient de :
- voies de service et bretelles à 30–150 m ;
- passages supérieurs dans les échangeurs (A-40/A-73, échangeurs de Ouagadougou) ;
- dérive GPS en canyon urbain (centre-ville de Montréal ou de Toronto) ;
- demi-tours.

Recommandations, à mettre dans le code client et non dans le pack :
1. **Cooldown par zone de 20 min** (déjà prévu) **et en plus un budget global** : au plus 1 cue vocal par 90 s et au plus 6 par heure. Au-delà, l'app affiche seulement un indicateur silencieux. Les clusters denses de Montréal (≈ 1,1 km d'espacement) peuvent sinon enchaîner les cues.
2. **Une seule annonce vocale par zone et par trajet.** Un nouveau passage dans le même trajet donne une simple bannière.
3. Exiger que **`horizontalAccuracy` soit au plus égale à la moitié du rayon de la zone** et que le cap soit valide (`course >= 0`). Sinon, pas de cue : on échoue fermé, comme pour le reste de l'app.
4. Pour les motos, garder une anticipation d'au moins 15 s mais **ne jamais exiger d'interaction**. Le cue fait moins de 12 mots, sans bip agressif, et la bannière disparaît seule.
5. Les briefings de contexte se lisent **au démarrage du trajet ou à l'arrêt** (moins de 5 km/h), jamais en roulant.
6. Avant d'affirmer une précision, rejouer la simulation sur **les 126 trajets réels stockés**, en mode shadow sans voix. Il faut mesurer le nombre de déclenchements par heure de conduite et la part sur des routes parallèles.

---

## 4. Pondérations du pack curé

- `moto_risk_weight ∈ [1,0 ; 2,0]` et `car_risk_weight ∈ [1,0 ; 1,5]` sont des **poids de priorisation des alertes**, pas des probabilités ni des multiplicateurs de risque. Ils servent à choisir quelle zone annoncer quand le budget est limité.
- Construction déterministe :
  - **Moto** : base par gravité (critique 1,6 / élevée 1,4 / moyenne 1,2).
    - +0,2 pour les axes urbains BF à forte part de deux-roues.
    - +0,1 pour les corridors RN BF (poids lourds, dépassements).
    - Clusters CA : +min(0,3 ; 2 × part moto observée).
    - Plafond à 2,0.
  - **Voiture** : base par gravité (1,3 / 1,2 / 1,1), +0,1 pour un échangeur ou un corridor rapide, plafond à 1,5.
- Le `moto_severity_multiplier = 9.67` du `risk_model` est conservé tel quel, comme demandé, mais **il ne faut pas multiplier un score par 9,67**. C'est un ratio de gravité par collision, issu d'un champ mal nommé (§2.3). Si un multiplicateur est nécessaire, 5,37 (Montréal, urbain, modalités séparées) est le plus défendable pour le contexte urbain.
- `hourly_risk_*` mesure une **fréquence de collisions** (exposition au trafic) et non un risque par trajet. Le pic de 15 h à 19 h est d'abord l'heure de pointe. C'est utilisable pour le briefing `peak_hour`, pas pour dire « vous avez 1,9× plus de risque maintenant ».

---

## 5. Corrections à faire dans le Colab avant la v2

1. Toronto : `acclass == "Fatal"` en égalité stricte, et heure tirée de la colonne `TIME`.
2. SAAQ : renommer `moto_to_car_fatality_ratio` en `moto_to_car_severe_or_fatal_ratio` et réparer `monthly_moto` et les heures.
3. Dériver `night_severity_multiplier` des données (1,65 pour Montréal) au lieu de 1,45 codé en dur.
4. Vérifier la part du cluster Montréal n°1 qui tombe exactement sur une coordonnée répétée (point de géocodage par défaut).
5. Archiver les documents ONASER/BNSP (URL, date, PDF) ou garder les zones BF en `a_verifier`.
6. Refaire la simulation de geofence avec bruit GPS, routes parallèles à 50–150 m et vrais trajets.
