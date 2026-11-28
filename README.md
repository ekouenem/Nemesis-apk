# NEMESIS Android — v0.1.0-beta.17.1

Préversion à installer manuellement, **Android 8.0 / API 26 minimum**. Le moteur d’inférence par défaut est NemApi ; TokenHarbor est un choix explicite dans les réglages. Ouvrir l’accueil ne lance ni le serveur NemApi ni sa WebView. La prochaine requête réveille le moteur choisi.

## Installer ou mettre à jour

La [page des releases](https://github.com/ekouenem/Nemesis-apk/releases) fait foi pour les versions publiées. La [beta.16 universelle](https://github.com/ekouenem/Nemesis-apk/releases/tag/v0.1.0-beta.16) reste disponible. Le correctif beta.17.1 est construit en trois variantes :

| Appareil | APK |
| --- | --- |
| Intel 32 ou 64 bits (`x86`, `x86_64`) | `NEMESIS-v0.1.0-beta.17.1-x86.apk` |
| ARM 32 bits (`armeabi-v7a`) | `NEMESIS-v0.1.0-beta.17.1-armeabi-v7a.apk` |
| ARM 64 bits (`arm64-v8a`) | `NEMESIS-v0.1.0-beta.17.1-arm64-v8a.apk` |

Avec ADB, `adb shell getprop ro.product.cpu.abilist` indique les ABI prises en charge par **l’OS**, pas seulement par le processeur. Installer **un seul APK par-dessus la version existante**, sans désinstaller ni effacer les données. Les builds `release` (`versionCode 22`, `targetSdk 28`) ne sont pas débogables. Ils conservent le certificat de développement historique pour permettre la mise à jour ; il ne s’agit pas d’une signature de production Google Play.

## Correctif beta.17.1

[Recette sur Android 8.1 ARM32, limites et empreintes des trois APK](docs/RECETTE-BETA17.1-OREO.md).

- **Alpine ARM32.** Le terminal, le mode Code et l’aperçu utilisent désormais le même environnement Linux : `/tmp` dans l’invité, informations du processus et du CPU disponibles, chemins Python et bibliothèques Android non transmis aux interpréteurs. Sur un noyau ARM 3.x, PRoot utilise son mode de compatibilité avec la **vraie** version du noyau et Node utilise `--jitless` (sans JIT ; WebAssembly peut être indisponible). L’installateur vérifie du code Python **et** JavaScript. Un volume beta.17 se revérifie sur place sans réinitialiser les paquets, l’utilisateur ni le workspace.
- **Paquets après installation.** Sur ARM32, les entrées officielles Alpine 3.22 du terminal passent par le même HTTPS vérifié que lors de l’installation. Le relais privé est arrêté avec la commande, le terminal ou l’aperçu. Le fichier de dépôts d’origine, les miroirs personnels et les signatures `apk` sont conservés. Pas de résolveur effacé lorsqu’Android ne fournit pas de DNS.
- **NemApi.** Plus de notification permanente « NEMESIS actif », de relance périodique ni de réveil du moteur au démarrage du téléphone. Une tâche déjà lancée continue quand on quitte l’interface. Android peut afficher **« Tâche NEMESIS en cours »** pendant cette tâche en arrière-plan ; elle disparaît au retour ou à la fin. Quand l’app n’est plus visible et qu’aucune tâche ne tourne, le port et le navigateur sont libérés après quatre secondes. Les discussions et le stockage de session sont conservés.

## Changements depuis beta.16

- **Alpine / ARM32** : sélection par ABI du processus et du binaire PRoot, reprise du téléchargement et de l’installation, activation sans écraser un volume existant, vérification des paquets et de leurs permissions. L’installateur ARM32 lit le dépôt Alpine officiel en HTTPS depuis l’application ; les signatures des paquets restent obligatoires. Voir la [note technique ARMv7](docs/ARMV7-TLS-CA-BETA11.md).
- **Agent et Code** : une bande d’activité repliable, navigation par discussion ou projet, traitement des documents et export PDF. Les rappels ont un propriétaire et sont déclenchés par Android. Voir l’[inventaire des outils](docs/OUTILS-AGENT-CODE.md).
- **Moteurs et stockage** : [sélection de l’inférence](docs/TOKENHARBOR.md) et [volumes Linux](docs/VOLUMES-LINUX.md). Le shell isolé et les relais réseau de la [démo](docs/PREVIEW-TOOLS.md) ne sont pas des services fournis par l’APK normal.

## Vérification historique de beta.17

- Comparaison de `nemapi/` et `nemapi-embedded/` contre `v0.1.0-beta.16` ; 15 tests JVM (six classes, dont celles du module autonome), cinq scripts JavaScript hors ligne et 177 tests Python réussis. Aucun test avec un vrai compte DeepSeek ni envoi d’un message au fournisseur.
- Certificat de l’APK beta.16 publié et des trois variantes identique : SHA-256 `ac7c51518c090e438392874c77a6968d7cb16ca711850e6b068dee67188e9347`. Manifeste, ABI, ELF PRoot et assets NemApi vérifiés dans chaque APK.
- La [fiche de validation ARM32](docs/VALIDATION-BETA17.md) distingue les résultats obtenus avec l’APK final de ceux de la candidate précédente. Debian PRoot/APT conserve ses [limites connues](docs/DEBUG-DEBIAN-PROOT-APT.md).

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
