# Recette NEMESIS beta.17.1 — Android 8.1 ARM32

Banc jetable, sans compte, sans noVNC, sans page fournisseur. Cette fiche distingue les tests de binaires et les tests de l’application. Le simple démarrage des services ou l’affichage d’une version ne vaut pas exécution du scénario.

## Livrables identifiés

`com.nemesis.apk`, version `0.1.0-beta.17.1`, code **22**. Certificat SHA-256 historique : `ac7c51518c090e438392874c77a6968d7cb16ca711850e6b068dee67188e9347`. Manifestes, APK Signature Scheme v2, ELF PRoot/talloc/shmem et SHA-256 des trois APK contrôlés.

| Variante | SHA-256 de l’APK finale |
|---|---|
| `armeabi-v7a` | `539a8da6568945086283dfa3a0fafc1a23c515ecc11140fba84bd71044b30586` |
| `arm64-v8a` | `52facd9966e9c142c5b4cd5f1de283493469e5b651b4e49bd3597fa84ebc793b` |
| Intel `x86` et `x86_64` | `3e0cb9534cc07330ea299c7864d30467aaf85d99d9ca1422bc88a1c9cbd5e174` |

- 182 tests Python hôte, 15 tests JVM dans 6 classes, 5 scripts JavaScript réussis.
- Android 8.1 Intel, APK **finale** identifiée par le SHA-256 du `base.apk` installé : `idleBackgroundAndWake`, **OK (1 test)**. Aucune notification 4101 au repos, aucun job périodique 4102, notification 4103 seulement pour le tour actif en arrière-plan. Le tour local s’achève après Home ; serveur et WebView sont libérés et repartent à la demande suivante. `mobile_agent.send` est remplacé dans l’instrumentation par une barrière locale ; cela ne teste pas un fournisseur distant.
- Sur un noyau Android 3.18.74+ avec bionic ARM32 mais **sans framework**, Python calcule 42 et Node 49 aussi bien avec le profil de lancement antérieur qu’avec le nouveau (4 codes zéro, source d’entropie initialisée). Ce constat **ne reproduit pas** les signaux 139/133 du téléphone et ne prouve pas leur cause.
- Le banc Android 8.1 a mis en évidence le vrai lien système `/data/user/0 → /data/data`. Sans résolution de la racine privée, le contrôle anti-liens du fichier des dépôts pouvait ignorer le relais. Le correctif résout uniquement la racine fournie par Android ; un lien créé dans le guest reste refusé. Un test de régression couvre les deux comportements.

## Profil et protocole ARM32

Système Android 8.1.0/API 27, `zygote32`, ABI `armeabi-v7a,armeabi`, QEMU en AArch32, noyau AOSP **3.18.74+ `armv7l`** (téléphone **3.18.79**, pas le même appareil). Une adaptation de banc remplace la sortie vidéo propre au Raspberry Pi par un compositeur HWC logiciel, un framebuffer Linux RAM et un rétroéclairage simulé. Il ne s’agit pas d’une modification de l’APK. Système de test `userdebug`, SELinux permissif, QEMU sans écran distant ; sorties du guest limitées au CDN HTTPS officiel Alpine. `/data` est privé et distinct pour chaque profil, sans compte ni copie de données utilisateur.

- **Vierge :** installer les deux APK signées (application et instrumentation), contrôler le SHA de `pm path com.nemesis.apk`, exécuter `idleBackgroundAndWake`. Exécuter `nativeArm32Alpine` sur volume absent, arrêter le processus, exécuter le même test avec `-e expectInstalled true`.
- **Migration :** sur un autre disque, installer l’APK publique `.17`/21, SHA `c492998083390e91eb6c1d12a238bb017f1bd3deee9a1bbea8d38fed9c5804ed`. `seedPreviousArm32` fait créer le volume par **cette application**, enregistre une conversation et un fichier témoin. Installer la `.17.1` avec `pm install -r` sans désinstallation ni effacement. `nativeArm32Alpine -e expectMigration true` vérifie le contenu et l’inode du témoin, l’ID et le titre de la conversation, l’absence puis la création du marqueur de vérification des interpréteurs.
- Pour chaque appel : `am instrument -w -r -e releaseSandbox true -e class com.nemesis.apk.ReleaseAcceptanceTest#<méthode> com.nemesis.apk.test/androidx.test.runner.AndroidJUnitRunner`. Utiliser l’APK d’instrumentation **release**, même certificat que l’application. Exiger `OK (1 test)` **et** le marqueur `proof` de fin. Un test ignoré n’est pas un succès.
- Pour Alpine : calcul Python `-c` et stdin, import `sqlite3`/`ssl`, venv exécutable, import et démarrage de pip, JS Node lisant le FS, npm, `apk --no-cache update/add sqlite`, requête SQLite rendant 42 et PTY `REL_PTY_armhf_42_49` construit par les deux interpréteurs. Aucune désactivation de TLS ni des signatures `apk`.


### Contrôle complémentaire pip (hors framework)

Sur le banc natif ARM32/3.18.74+ sans carte réseau, le profil de lancement final a aussi exécuté un script par stdin (`STDIN=42`), créé un venv (`VENV=42`), installé une petite wheel locale avec `python3 -m pip install --no-index --no-deps --target …`, puis importé ce module depuis le venv (`INSTALLED_WHEEL=42`). Node a lu `/etc/alpine-release` et rendu `3.22.8:49` ; SQLite a rendu `42`. Statut global **0**. Cela démontre l’installation et l’import par pip dans ce banc natif ; ce n’est ni un test du PyPI public ni une preuve de correction sur le téléphone physique.

## Résultats sur les APK finales

| Profil Oreo ARM32 | Résultat dans le processus de l’application |
|---|---|
| Installation vierge | `nativeArm32Alpine` : Python `-c` et stdin, venv, pip, JS/npm, paquets signés, SQLite et PTY : **OK (1 test)**. |
| Après arrêt et réouverture | Même contrôle avec `expectInstalled=true` : **OK (1 test)**, volume réutilisé. |
| Mise à jour depuis l’APK publique `.17` | `seedPreviousArm32` puis `pm install -r` et `expectMigration=true` : **OK (1 test) chacun**. Fichier (contenu et inode) et conversation conservés ; mêmes commandes et PTY réussis. |
| Tâche et moteur local | `idleBackgroundAndWake` : **OK (1 test)** sur ARM32 et, séparément, sur Intel API 27. |

Les empreintes des APK installées par PackageManager concordent avec celles du tableau. Le cas initial du téléphone n’a pas été enregistré sur ce matériel physique. La recette établit le fonctionnement sur ce profil émulateur, non une garantie pour tous les noyaux OEM. L’APK ARM64 a été validée côté binaire, pas dynamiquement sur un appareil ARM64. Aucun fournisseur d’inférence ni compte distant n’a servi à ces tests.
