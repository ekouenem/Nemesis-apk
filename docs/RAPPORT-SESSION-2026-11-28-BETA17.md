# Rapport de session — NEMESIS Android beta.17

**28 novembre 2026 · [ekouenem/Nemesis-apk](https://github.com/ekouenem/Nemesis-apk)**

La [beta.17](https://github.com/ekouenem/Nemesis-apk/releases/tag/v0.1.0-beta.17) a été publiée à **17:47 UTC** avec trois APK. Alpine a été installé puis rouvert dans l’APK ARM32 final sur Android émulé. **La prochaine vérification utile est celle du téléphone ARM32 qui présentait le problème**, pas une nouvelle compilation. Le Codespace a été arrêté après la livraison ; ce rapport a été déposé sans le redémarrer.

## Ce qui a été livré

- **Alpine et réseau.** NEMESIS choisit le binaire PRoot selon l’ABI du processus Android (`armeabi-v7a` → Alpine `armhf`). Sur ARM32, l’application télécharge depuis le dépôt Alpine officiel en HTTPS ; `apk` vérifie toujours les signatures. L’installateur gère la reprise, vérifie les outils, les permissions et `sudo`, puis active le volume sans écraser une installation existante.
- **Agent, Code et rappels.** La version réunit la bande d’activité repliable, la navigation par discussion ou projet, les volumes de travail et l’export de documents/PDF. Un rappel garde le fil qui l’a créé : Android déclenche l’alarme et le résultat revient dans ce fil. Les contrôles de démo ont distingué l’alarme et les accès réseau réels des réponses de modèle simulées. Voir l’[inventaire des outils et essais](https://github.com/ekouenem/Nemesis-apk/blob/v0.1.0-beta.17/docs/OUTILS-AGENT-CODE.md).
- **Inférence.** La logique NEMESIS de sélection et de reprise du moteur a changé, **pas NemApi** : aucun écart depuis la beta.16 dans `nemapi/` ni `nemapi-embedded/`, et les assets embarqués ont été comparés octet par octet. NemApi reste le choix par défaut ; TokenHarbor est un choix explicite. Le moteur inactif n’a pas à ouvrir son interface.

### Identifier le bon binaire

`com.nemesis.apk` · `versionName 0.1.0-beta.17` · `versionCode 21` · Android 8.0/API 26 minimum, cible API 28. Les trois APK release sont non débogables et signés avec le même certificat que la beta.16 : installer **un seul APK compatible avec l’OS**, par-dessus la version existante. La [beta.16 universelle](https://github.com/ekouenem/Nemesis-apk/releases/tag/v0.1.0-beta.16) est intacte ; **aucune beta.16.1 n’a été publiée**.

| Architecture Android | APK publié | SHA-256 vérifié sur GitHub |
| --- | --- | --- |
| ARM 32 bits | [armeabi-v7a.apk](https://github.com/ekouenem/Nemesis-apk/releases/download/v0.1.0-beta.17/NEMESIS-v0.1.0-beta.17-armeabi-v7a.apk) | `c492998083390e91eb6c1d12a238bb017f1bd3deee9a1bbea8d38fed9c5804ed` |
| ARM 64 bits | [arm64-v8a.apk](https://github.com/ekouenem/Nemesis-apk/releases/download/v0.1.0-beta.17/NEMESIS-v0.1.0-beta.17-arm64-v8a.apk) | `95eb9e31b1640f3b7c2e9fa69d46db6577ed7ca585b50c4665d92bb5a7868717` |
| Intel 32 et 64 bits | [x86.apk](https://github.com/ekouenem/Nemesis-apk/releases/download/v0.1.0-beta.17/NEMESIS-v0.1.0-beta.17-x86.apk) (`x86` + `x86_64`) | `819900d4ab62c01e618aa9d444a5e1fe8ab559f250bfad93373875e14a57a8ef` |

Le code de version est dans [`c86c7eb`](https://github.com/ekouenem/Nemesis-apk/commit/c86c7ebe3969a0f5fd833af7b253925c497bd8e5). Le tag publié pointe sur [`6709336`](https://github.com/ekouenem/Nemesis-apk/commit/6709336bfe4d9cf1fd9242d75a4e2460e47d3fd4), qui ajoute les résultats finaux. Le présent rapport est postérieur au tag et ne change pas les APK.

## Ce qui a été prouvé — et ce qui ne l’a pas été

| Vérification | Résultat observé |
| --- | --- |
| **Alpine ARM32 : installation neuve** | Android 11/API 30, noyau `armv7l`, `zygote32`, aucune ABI 64 bits. L’empreinte du `base.apk` installé correspond à l’APK publié. Depuis le processus NEMESIS : progression `complete` à 100 %, étape `[verify]`, activation, puis `REL_PTY_armhf` dans le terminal interactif. `OK (1 test)`. |
| **Alpine ARM32 : persistance** | Après arrêt forcé de NEMESIS, le test `expectInstalled=true` a retrouvé le même volume et obtenu à nouveau `REL_PTY_armhf` et `OK (1 test)`. Dans Code : Alpine 3.22.8, Python 32 bits, Node v22.23.5, npm 11.6.4 et Git 2.49.1. |
| **NemApi intégré, APK Intel final** | Android 8.1/API 27, réseau sortant coupé, WebView sur `about:blank`. Sélection, arrêt et reprise réussis ; `/v1/models` renvoie `200` avec l’autorisation locale et refuse l’accès sans elle. Le pont Python reprend. `OK (1 test)`. **Aucune requête à DeepSeek** ; la disponibilité du service distant n’est pas établie. |
| **Régressions** | 177 tests Python, 15 tests JVM NemApi et cinq suites JavaScript réussis. Manifestes, certificats, ABI et bibliothèques natives contrôlés dans les trois APK. |

**Limites.** Sur le banc QEMU/Waydroid, un premier essai a rendu `INSTRUMENTATION_ABORTED: System has crashed.` C’était un redémarrage du système Android, pas la preuve d’un crash de NEMESIS. Les deux passages concluants ont utilisé le stockage privé de l’application sur un appareil virtuel sans compte (SELinux désactivé, stockage externe FUSE désactivé). Ils ne reproduisent pas les protections d’un téléphone constructeur. L’installation Alpine sur ARM64 n’a pas fait l’objet d’une nouvelle recette complète dans cette session. La [fiche de validation](https://github.com/ekouenem/Nemesis-apk/blob/v0.1.0-beta.17/docs/VALIDATION-BETA17.md) contient les commandes de rejeu et les critères exacts.

## Reprendre à la prochaine session

1. **Sur le téléphone signalé**, relever la version Android et l’ABI de l’OS (`adb shell getprop ro.product.cpu.abilist` si ADB est disponible). Mettre à jour sans désinstaller NEMESIS ni effacer ses données. Si Alpine est déjà installé, tester d’abord ce volume ; pour un essai à neuf, utiliser un profil de test séparé.
2. **Dans le terminal Alpine de NEMESIS**, exécuter `cat /etc/alpine-release` et `/sbin/apk --print-arch` : sur l’APK ARM32, attendre `3.22.8` et `armhf`. Forcer l’arrêt de l’application, la rouvrir et répéter sur le même volume. Si l’échec persiste, relever l’heure, l’APK, l’étape ou le pourcentage et l’extrait anonymisé du journal d’installation. Distinguer un refus d’installation, une fermeture de NEMESIS et un redémarrage d’Android.
3. **Côté dépôt**, repartir de `main` et de la [fiche de validation](https://github.com/ekouenem/Nemesis-apk/blob/v0.1.0-beta.17/docs/VALIDATION-BETA17.md), pas d’un disque temporaire du Codespace. Pour enquêter : [`proot_runtime.py`](https://github.com/ekouenem/Nemesis-apk/blob/v0.1.0-beta.17/app/src/main/python/proot_runtime.py), [`alpine_install_transport.py`](https://github.com/ekouenem/Nemesis-apk/blob/v0.1.0-beta.17/app/src/main/python/alpine_install_transport.py) et [`ReleaseAcceptanceTest.kt`](https://github.com/ekouenem/Nemesis-apk/blob/v0.1.0-beta.17/app/src/androidTest/java/com/nemesis/apk/ReleaseAcceptanceTest.kt). Ne pas republier la beta.17 pour la tester. Conserver les essais NemApi hors ligne ; ne pas ouvrir un fournisseur, créer de compte ou envoyer de message sans nouvel accord.
