# NEMESIS Android

**Votre agent IA personnel, directement sur Android.**

NEMESIS Android rassemble le moteur Python de [NEMESIS-AGENT](https://github.com/teteekoue/NEMESIS-AGENT)
et une intégration mobile de [NemApi](https://github.com/teteekoue/NemApi) dans une application Android
native. L'agent, ses outils et son interface fonctionnent sur le téléphone ; NemApi relie les requêtes
à une session web de modèle dans une WebView intégrée.

> Le moteur d'agent est exécuté sur l'appareil, mais le modèle d'IA n'est pas embarqué : les requêtes
> destinées au fournisseur sont transmises par la session web connectée.

**Gratuit et open source sous MIT.** NEMESIS et NemApi ne facturent pas l'utilisation au token et ne
nécessitent pas de clé API fournisseur. Un compte fournisseur connecté et une connexion Internet restent
nécessaires ; les offres, limites et conditions du fournisseur, ainsi que les coûts d'accès réseau ou de
l'appareil, restent indépendants du projet.

## Deux projets réunis

- **NEMESIS** fournit le moteur d'agent Python adapté à Android : conversations, outils, mémoire,
  workspaces et modes de travail.
- **NemApi** fournit la passerelle vers le modèle web : l'application ouvre une session DeepSeek dans
  sa WebView et échange avec elle à travers une API locale compatible OpenAI.
- **NEMESIS Android** associe ces deux composants à une interface Android native afin de proposer un
  agent personnel utilisable depuis le téléphone.

```text
Interface Android native
          │
          ▼
Moteur NEMESIS adapté (Python embarqué)
          │
          ▼
NemApi intégré (API locale + WebView)
          │
          ▼
Session web DeepSeek ──► réponse au moteur et à ses outils
```

L'adaptation Android évolue indépendamment des dépôts sources : elle ne promet pas une parité complète
avec toutes les fonctions de NEMESIS sur ordinateur ni avec chaque variante de NemApi.

## Ce que l'application apporte

- **Agent personnel** avec des conversations persistantes et une mémoire contrôlable.
- **Modes Agent, Work et Code**, avec des projets et des espaces de travail dédiés.
- **Outils de travail intégrés** pour les conversations, les fichiers et les tâches de code, selon les
  capacités configurées sur l'appareil.
- **Moteur Python embarqué** : l'orchestration de l'agent s'exécute sur Android, sans serveur NEMESIS
  externe à administrer.
- **NemApi intégré** : l'accès au modèle passe par une session web dans la WebView, sans clé API
  fournisseur ni facturation API au token par l'application.
- **Données de l'application conservées localement** dans l'espace privé Android, sous réserve des
  sauvegardes et réglages de l'appareil.

## Démarrer

1. Consultez la [page des releases](https://github.com/teteekoue/Nemesis-apk/releases) pour les APK
   publiées. Si aucune APK adaptée n'y est proposée, compilez l'application depuis les sources.
2. Installez l'application sur un appareil Android 8.0 ou ultérieur.
3. Ouvrez l'application et connectez-vous manuellement au compte du fournisseur dans la WebView lorsque
   nécessaire. NEMESIS ne contourne pas les validations ni les défis de connexion du fournisseur.
4. Utilisez le mode Agent, Work ou Code et choisissez le projet ou l'espace de travail pertinent.

L'accès au fournisseur dépend de sa session web et de ses propres règles. La connexion et l'inférence
nécessitent Internet ; les outils exécutés sur l'appareil dépendent des permissions et des composants
configurés.

## Architecture du dépôt

| Chemin | Rôle |
|---|---|
| `app/` | Application Android native, cycle de vie, interface et services |
| `app/src/main/python/` | Adaptation Android du moteur Python NEMESIS |
| `nemapi-embedded/` | Module NemApi intégré à l'application |
| `nemapi/` | Sources et documentation de l'adaptation NemApi pour NEMESIS |
| `tests/` | Tests Python, Android et JavaScript |
| `docs/` | Documentation technique, validations et notes de fonctionnement |
| `third_party/` | Dépendances tierces et notices associées |

## Compiler depuis les sources

Prérequis : JDK 21, Android SDK configuré et dépendances Gradle accessibles.

```bash
git clone https://github.com/teteekoue/Nemesis-apk.git
cd Nemesis-apk
./gradlew :app:assembleDebug
```

L'APK de débogage est générée dans `app/build/outputs/apk/debug/`. Pour les tests et les consignes
propres au dépôt, consultez [`AGENTS.md`](AGENTS.md), les dossiers [`tests/`](tests/) et
[`docs/`](docs/).

## Sécurité et confidentialité

- La connexion au fournisseur s'effectue dans la WebView intégrée ; les prompts envoyés au modèle
  sont traités par le fournisseur selon ses propres conditions et règles de confidentialité.
- Les outils de l'agent peuvent agir sur les fichiers et espaces de travail configurés. Sauvegardez
  les données importantes et vérifiez les permissions avant de les utiliser.
- L'API locale NemApi est destinée à l'intégration sur l'appareil. Ne l'exposez pas à un réseau public
  ou non fiable ; une API locale ne constitue pas à elle seule une authentification entre applications.
- Ne publiez pas de clés, cookies, sauvegardes de session ou données privées dans le dépôt.

## Projets liés

| Projet | Rôle |
|---|---|
| [NEMESIS-AGENT](https://github.com/teteekoue/NEMESIS-AGENT) | Moteur Python et agent pour ordinateur, source de l'adaptation NEMESIS |
| [NemApi](https://github.com/teteekoue/NemApi) | Passerelle principale compatible OpenAI et extension Chromium |
| [NemApi-Apk-standalone](https://github.com/teteekoue/NemApi-Apk-standalone) | Variante Android de NemApi utilisant une WebView persistante |
| [NemApiBridge](https://github.com/teteekoue/NemApiBridge) | Variante Android qui pilote des applications IA natives |

## Licence

Le code NEMESIS Android est distribué sous **licence MIT**. Consultez [`LICENSE-NEMESIS`](LICENSE-NEMESIS)
et [`nemapi/LICENSE-UPSTREAM`](nemapi/LICENSE-UPSTREAM). Les composants tiers embarqués conservent leurs
licences et notices propres ; voir [`THIRD_PARTY-NATIVE.md`](THIRD_PARTY-NATIVE.md),
[`SKILLS-SOURCES.md`](SKILLS-SOURCES.md) et les fichiers de licence associés dans le dépôt. La licence MIT
ne couvre pas les services, marques ou contenus des fournisseurs tiers.
