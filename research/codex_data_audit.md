## Verdict

Viim dispose d’une base de prévention utile, avec des conseils adaptés aux motos et aux voitures et des garde-fous de qualité sur les trajets. **Sa principale faiblesse est la précision suggérée par certaines données** : une zone historique n’est pas nécessairement dangereuse aujourd’hui, une prévision météo ne décrit pas l’état réel de la chaussée, et un prix officiel ne garantit pas un coût individuel exact.

Cet audit porte sur les fichiers et chemins de code inspectés, sans validation sur route ni mesure de l’exactitude des modèles.

## Zones et météo

**Points forts.** Le pack distingue explicitement les données historiques du temps réel et interdit plusieurs formulations trompeuses. Les conseils moto — visibilité, adhérence, angles morts — et voiture — distances, surveillance des deux-roues — sont généralement pertinents. Les zones canadiennes de Montréal et Toronto proviennent d’agrégations de données officielles, effectuées par Viim. [Pack de prévention](/Users/lookasbrook/05_Dev/apps/Viim-ios/shared-data/viim-prevention-pack-v1.json:1)

**Limites réelles.**

- Le rayon de **50 km** est un filtre de proximité à vol d’oiseau, pas une analyse d’itinéraire. Une zone peut être proche sans se trouver sur le trajet. Les 40 zones couvrent surtout Ouagadougou, quelques axes burkinabè, Montréal et Toronto : une liste vide ne signifie donc pas « route sûre ». Les zones elles-mêmes ont des rayons beaucoup plus petits, de 240 à 550 m environ. [Moteur iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Services/RoadCompanionEngine.swift:340)
- Les **18 zones BF et quatre zones de Québec sont marquées « à vérifier »**. Certaines coordonnées BF sont explicitement approximatives ; l’une associe même un titre à une résolution OSM portant un autre nom. Les 18 zones Montréal/Toronto reposent sur des événements historiques, sans dénominateur de trafic : leur nombre ne démontre pas un risque par trajet. Le pack reconnaît aussi un défaut de classification des décès à Toronto et une simulation de géorepérage non probante.
- Les seuils météo sont des **heuristiques utiles, non des mesures de route validées**. À ≤ 1 °C avec précipitation ou neige, Viim signale un verglas *possible*, sans connaître la température du revêtement ; inversement, du verglas peut subsister sans précipitation en cours. Le seuil de neige de 0,2 cm/h décrit une chute, pas une accumulation sur la route. À 7 mm/h, « visibilité réduite » est affirmé sans mesure correspondante. [Règles météo](/Users/lookasbrook/05_Dev/apps/Viim-ios/shared-data/viim-road-conditions-v1.json:1)
- Au BF, **150 µg/m³ de poussière ou une visibilité ≤ 1 500 m** déclenche « Harmattan » : une faible visibilité peut avoir une autre cause et une concentration modélisée ne prouve pas une visibilité réduite. À **40 °C**, le déclenchement utilise la température de l’air alors que l’étiquette dit « ressentis ». Une probabilité de pluie ≥ 65 % peut également déclencher « chaussée mouillée », même sans pluie observée. [Évaluation iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Services/RoadConditionsEngine.swift:361)
- Open-Meteo fournit des données modélisées, arrondies géographiquement à 0,05° et mises en cache 30 minutes : elles ne confirment pas une condition à une intersection. Le backend remplace plusieurs valeurs manquantes par zéro ; en repli direct, iOS utilise notamment la **première** probabilité horaire du jour et peut remplacer une visibilité absente par 10 km. Cela peut masquer ou inventer une condition favorable. [Backend météo](/Users/lookasbrook/05_Dev/apps/Viim-ios/backend/src/services/weatherProvider.js:1), [client météo iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Services/WeatherClient.swift:130)

## Carburant et coût

**Les chiffres BF correspondent à Ouagadougou, mais leur présentation nationale est inexacte.** Le site de la SONABHY affiche 850/750 FCFA par litre à Ouagadougou et **845/745 à Bobo-Dioulasso**. Viim applique pourtant 850/750 à tout le pays, avec une date fixe au 10 août 2026, côté backend comme iOS. Le backend ne vérifie pas si ce tarif a changé ; iOS accepte cette source jusqu’à 365 jours. Le rafraîchissement automatique ne vérifie donc pas le prix BF à la source. [SONABHY](https://www.sonabhy.bf/), [backend carburant](/Users/lookasbrook/05_Dev/apps/Viim-ios/backend/src/services/fuelPriceProvider.js:1), [contrat iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Onboarding/OnboardingStore.swift:144)

Au Canada, les sources sont pertinentes mais leur portée doit rester visible : l’Ontario publie des relevés **hebdomadaires**, tandis que Statistique Canada publie des moyennes **mensuelles** pour certaines villes et le Canada. Ce ne sont pas des prix de station en direct. Le backend couvre l’Ontario ; le coordinateur iOS interroge directement Ontario ou StatCan selon la région, avec repli national pour certaines localités et indisponibilité du diesel national. [Ontario](https://data.ontario.ca/en/dataset/fuels-price-survey-information), [Statistique Canada](https://www150.statcan.gc.ca/n1/en/catalogue/1810000101), [client iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Services/BackendAPIClient.swift:42)

Le **coût reste un ordre de grandeur**, même avec un bon prix : il dépend de la distance GPS, du profil de consommation, de la dynamique et du relief disponibles. Les données stockées incluent des bornes et des taux de couverture, ce qui est solide ; elles ne prouvent toutefois pas que ces bornes correspondent à une erreur mesurée sur des pleins réels. Une position vieille de 24 h peut servir à la synchronisation automatique du prix. [Synchronisation iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Services/AutoFuelPriceService.swift:30), [trajets iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Persistence/TripStore.swift:5)

## « Votre conduite » : indicateurs à ajouter

Les deux écrans affichent déjà les **trajets, kilomètres, durée, score, critères de conduite, litres et coût estimés** lorsqu’ils sont disponibles. Les ajouts les plus utiles seraient :

1. **Fourchette de litres et de coût**, et nombre de trajets couverts : ces bornes et compteurs existent dans le résumé iOS. Indiquer aussi la source, la zone et la date du prix, au moins dans un détail.
2. **Qualité de l’échantillon** : trajets exclus, couverture GPS et raison d’un score partiel. Le nombre de trajets contribuant au score est déjà affiché, mais pas toute cette information sur cet écran.
3. **Évolution sur une période comparable** et détail par trajet : distance, durée et scores sont enregistrés. Présenter une tendance seulement avec assez de données fiables.
4. **Vitesse moyenne et maximale par trajet**, déjà stockées sur iOS, avec prudence : elles ne démontrent ni excès de vitesse ni conduite dangereuse sans limite applicable et GPS fiable.

Le modèle iOS contient aussi un `scoreVigilance`, mais sa présence en stockage ne suffit pas à démontrer qu’il est alimenté et valide : **ne pas l’exposer comme mesure de fatigue ou d’attention sans validation**. L’écran Android contient un conseil dynamique fondé sur le critère le plus faible ; l’écran iOS utilise ici un conseil générique. [Vue iOS](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Features/Conduite/ConduiteView.swift:1), [vue Android](/Users/lookasbrook/05_Dev/apps/Viim-android-rewrite/android/app/src/main/java/com/yamstack/viim/ui/driving/ConduiteScreen.kt:1)

## Pastille bleue iOS

Elle indique une **utilisation de la localisation en arrière-plan**. Viim démarre des mises à jour continues et peut ouvrir une `CLBackgroundActivitySession`. Mettre `showsBackgroundLocationIndicator = false` ne supprime pas universellement l’indicateur : Apple précise qu’avec l’autorisation *Lorsque l’app est active*, le système l’affiche pour la localisation en arrière-plan. Le code cherche déjà à éviter cette session lorsque l’autorisation *Toujours* et une `CLServiceSession` active la couvrent sur iOS 18+. [LocationService](/Users/lookasbrook/05_Dev/apps/Viim-ios/ios/Viim/Services/LocationService.swift:500), [documentation Apple](https://developer.apple.com/documentation/corelocation/cllocationmanager/showsbackgroundlocationindicator)

Les options moins intrusives sont de **limiter le suivi continu aux trajets actifs**, arrêter rapidement la session à leur fin, ou proposer un mode manuel/en premier plan. Les changements significatifs et la surveillance de région peuvent aider au réveil, mais il faut tester les pertes de départs et la continuité sur appareil : le code indique précisément que ces mécanismes ne garantissent pas à eux seuls une collecte fiable. L’autorisation *Toujours* peut éviter la pastille dans certains cas, mais elle est plus large et doit rester justifiée et expliquée.

## Priorités concrètes

1. **Corriger les affirmations météo** : distinguer prévision, observation modélisée et état de chaussée inconnu ; corriger « ressentis » et conserver les valeurs manquantes comme inconnues.
2. **Qualifier les zones** : afficher leur caractère historique et leur source, éviter les classements pour les zones non vérifiées, contrôler les coordonnées BF et préciser qu’une absence de zone n’est pas une garantie.
3. **Corriger le prix BF** : utiliser des prix datés par zone quand ils sont disponibles, sinon annoncer explicitement une référence Ouagadougou ; prévoir expiration et mise à jour vérifiable.
4. **Rendre l’incertitude utile dans Votre conduite** : fourchettes, couverture, exclusions et provenance du prix ; calibrer ensuite les estimations contre des trajets et pleins réels.
5. **Tester le compromis de localisation sur appareils** : durée réelle des sessions, fréquence de la pastille et trajets manqués selon permission et version iOS.