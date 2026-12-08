# Viim Android — réécriture en cours

Cette version est une base de travail ; elle ne remplit pas encore la parité
fonctionnelle avec iOS. Les écrans signalent les fonctions indisponibles. Le
suivi réel, la synchronisation, les alertes, la carte, le profil et la plupart
des écrans et tests iOS restent à porter. Voir [PARITY-PLAN.md](PARITY-PLAN.md).

Le domaine comprend les contrats carburant, la normalisation des numéros,
le filtrage et une partie de la dynamique GPS et des scores. Un score de
vitesse est refusé si moins de 80 % de la durée est couverte par des paires
GPS exploitables ; les autres critères dépendent de la dynamique disponible.
Ces calculs ne sont pas encore reliés à une collecte de trajet opérationnelle.

Le socle Room comprend le journal de brouillons et la migration testée 1→2 ;
il ne couvre pas encore le stockage complet des trajets ni les migrations de
tous les modèles. Un coffre AES-256-GCM utilise Android Keystore et le dossier
`noBackupFilesDir` pour les profils médicaux et contacts, mais n’est pas encore
raccordé à l’interface ni validé sur un appareil physique. La détection de
collision et les alertes automatiques restent indisponibles.

## Vérifier

Monter le volume `Z Slim`, configurer le SDK Android et exécuter depuis
`android/` :

```sh
ANDROID_USER_HOME="/Volumes/Z Slim/Dev/Builds/Viim-ios/android-rewrite/android-user-home" \
GRADLE_USER_HOME="/Volumes/Z Slim/Dev/Builds/Viim-ios/android-rewrite/gradle-user-home" \
DEV_BUILDS_ROOT="/Volumes/Z Slim/Dev/Builds/Viim-ios/android-rewrite" \
./gradlew --project-cache-dir "/Volumes/Z Slim/Dev/Builds/Viim-ios/android-rewrite/gradle-project-cache" :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Les sorties sont produites sous le volume de build, notamment
`/Volumes/Z Slim/Dev/Builds/Viim-ios/android-rewrite/Viim-ios/main/android/app/outputs/apk/debug/app-debug.apk`.
La clé Maps, la signature de production et les essais sur appareil réel restent
nécessaires lorsque les modules correspondants seront intégrés.
