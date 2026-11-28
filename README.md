# NEMESIS Android — v0.1.0-beta.16.1

Préversion à installer manuellement, **Android 8.0 / API 26 minimum**. Le moteur d’inférence par défaut est NemApi ; TokenHarbor est un choix explicite dans les réglages. Les sources de NemApi et du module intégré n’ont pas changé depuis beta.16. Le code NEMESIS qui choisit et démarre le moteur a changé : le moteur inactif n’a pas à ouvrir son interface.

## Installer ou mettre à jour

La [page des releases](https://github.com/ekouenem/Nemesis-apk/releases) fait foi pour les versions publiées. La [beta.16 universelle](https://github.com/ekouenem/Nemesis-apk/releases/tag/v0.1.0-beta.16) reste disponible. Le correctif beta.16.1 est construit en trois variantes :

| Appareil | APK |
| --- | --- |
| Intel 32 ou 64 bits (`x86`, `x86_64`) | `NEMESIS-v0.1.0-beta.16.1-x86.apk` |
| ARM 32 bits (`armeabi-v7a`) | `NEMESIS-v0.1.0-beta.16.1-armeabi-v7a.apk` |
| ARM 64 bits (`arm64-v8a`) | `NEMESIS-v0.1.0-beta.16.1-arm64-v8a.apk` |

Avec ADB, `adb shell getprop ro.product.cpu.abilist` indique les ABI prises en charge par **l’OS**, pas seulement par le processeur. Installer **un seul APK par-dessus la version existante**, sans désinstaller ni effacer les données. Les builds `release` (`versionCode 20`, `targetSdk 28`) ne sont pas débogables. Ils conservent le certificat de développement historique pour permettre la mise à jour ; il ne s’agit pas d’une signature de production Google Play.

## Changements depuis beta.16

- **Alpine / ARM32** : sélection par ABI du processus et du binaire PRoot, reprise du téléchargement et de l’installation, activation sans écraser un volume existant, vérification des paquets et de leurs permissions. L’installateur ARM32 lit le dépôt Alpine officiel en HTTPS depuis l’application ; les signatures des paquets restent obligatoires. Voir la [note technique ARMv7](docs/ARMV7-TLS-CA-BETA11.md).
- **Agent et Code** : une bande d’activité repliable, navigation par discussion ou projet, traitement des documents et export PDF. Les rappels ont un propriétaire et sont déclenchés par Android. Voir l’[inventaire des outils](docs/OUTILS-AGENT-CODE.md).
- **Moteurs et stockage** : [sélection de l’inférence](docs/TOKENHARBOR.md) et [volumes Linux](docs/VOLUMES-LINUX.md). Le shell isolé et les relais réseau de la [démo](docs/PREVIEW-TOOLS.md) ne sont pas des services fournis par l’APK normal.

## Vérification

- Comparaison de `nemapi/` et `nemapi-embedded/` contre `v0.1.0-beta.16` ; 15 tests JVM (six classes, dont celles du module autonome), cinq scripts JavaScript hors ligne et 177 tests Python réussis. Aucun test avec un vrai compte DeepSeek ni envoi d’un message au fournisseur.
- Certificat de l’APK beta.16 publié et des trois variantes identique : SHA-256 `ac7c51518c090e438392874c77a6968d7cb16ca711850e6b068dee67188e9347`. Manifeste, ABI, ELF PRoot et assets NemApi vérifiés dans chaque APK.
- Compiler l’APK ARM32 et tester Alpine dans une VM Linux ne prouvent pas que l’installation dans Android fonctionne. La [fiche de validation de cette version](docs/VALIDATION-BETA16.1.md) distingue ces cas. Debian PRoot/APT conserve ses [limites connues](docs/DEBUG-DEBIAN-PROOT-APT.md).

## Fonctions de l’application

- NEMESIS Agent est le parcours par défaut ; Code et les projets ont leurs sections distinctes.
- Les projets sont des espaces Nemesis Code avec discussions et contexte partagés.
- Les conversations, réglages et workspaces restent dans les données privées locales de l’application ; sauvegarder les éléments importants avant toute manipulation.

## Reproduire les builds

Utiliser JDK 21, puis dans le Codespace :

```bash
export ANDROID_HOME=/workspaces/android-sdk
export ANDROID_SDK_ROOT=/workspaces/android-sdk
./gradlew --no-daemon --offline -PnemesisAbis=x86,x86_64 :app:assembleRelease
./gradlew --no-daemon --offline -PnemesisAbis=armeabi-v7a :app:assembleRelease
./gradlew --no-daemon --offline -PnemesisAbis=arm64-v8a :app:assembleRelease
```

Chaque commande produit `app/build/outputs/apk/release/app-release.apk` pour les ABI demandées. Ne jamais ajouter `credentials.txt`, clés API, cookies, keystores privés ou données d’émulateur au dépôt.
