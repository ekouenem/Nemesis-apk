# Validation — beta.17

## Binaire

`com.nemesis.apk`, code 21, API 26 à l’installation, cible 28. Les trois APK sont issus de `:app:assembleRelease` (non débogables). Empreintes SHA-256 :

```
95eb9e31b1640f3b7c2e9fa69d46db6577ed7ca585b50c4665d92bb5a7868717  NEMESIS-v0.1.0-beta.17-arm64-v8a.apk
c492998083390e91eb6c1d12a238bb017f1bd3deee9a1bbea8d38fed9c5804ed  NEMESIS-v0.1.0-beta.17-armeabi-v7a.apk
819900d4ab62c01e618aa9d444a5e1fe8ab559f250bfad93373875e14a57a8ef  NEMESIS-v0.1.0-beta.17-x86.apk
```

## NemApi

Comparaison au tag `v0.1.0-beta.16` : aucun diff suivi et aucun fichier nouveau dans `nemapi/` ou `nemapi-embedded/`. Les assets du module dans chacun des trois APK correspondent octet par octet aux sources. Les cinq classes de tests autonomes et `PacingTest` du module intégré ont été exécutés ensemble (15 tests réussis). `test-hook.js`, `test-continue.js` et les fixtures DOM, readiness et pièces jointes ont réussi. NEMESIS a sa propre logique de sélection du moteur : ne pas confondre son intégration, les tests locaux et la disponibilité réelle du fournisseur. Aucun compte, message ou page DeepSeek n’a été utilisé.

## Android ARM32

**Installation et réouverture réussies le 28 novembre 2026.** Le test a utilisé l’APK release ARM32 ci-dessus, sans modification, sur Android 11 / API 30 : CPU Cortex-A15 émulé par QEMU, noyau `armv7l`, `zygote32`, ABI primaire `armeabi-v7a`, aucune ABI 64 bits. Le gestionnaire de paquets Android a installé l’application et l’instrumentation ; l’installateur Alpine s’est exécuté dans le processus NEMESIS, sous son UID applicatif, pas depuis un shell privilégié.

| Passage de `nativeArm32Alpine` | Preuve dans le terminal de l’application | Résultat AndroidJUnitRunner |
| --- | --- | --- |
| Profil vierge, téléchargement et installation des paquets signés | `REL_PTY_armhf` | `OK (1 test)` — 70,432 s |
| Même volume après `am force-stop com.nemesis.apk` ; `expectInstalled=true` | `REL_PTY_armhf` | `OK (1 test)` — 5,531 s |

Dans les deux passages, l’installateur a déclaré `complete` à 100 %, la phase `[verify]` était présente et le profil Alpine a pu être activé. Depuis une session Code : Alpine **3.22.8**, Python avec pointeurs **32 bits**, Node **v22.23.5**, npm **11.6.4**, Git **2.49.1**. La vérification de l’installateur comprend un essai de `sudo` depuis le compte `nemesis`. La preuve du terminal est la **sortie** d’une commande `printf` : l’écho du texte saisi ne peut pas produire le marqueur attendu.

**Portée.** Image LineageOS/Waydroid 32 bits uniquement, profil jetable sans compte, stockage privé persistant, SELinux désactivé ; réseau du téléphone limité au dépôt Alpine en HTTPS pour cette recette. Les redémarrages du service de stockage observés pendant la mise en place du téléphone virtuel ne constituent pas des plantages de NEMESIS. Le stockage externe FUSE a été désactivé sur cet appareil de test ; le contrôle porte sur le volume **privé de NEMESIS**. Un premier essai a été interrompu par le redémarrage du service système Android. Pour les deux passages concluants, QEMU a piloté l’horloge virtuelle à partir du nombre d’instructions : les durées du tableau sont celles du runner Android, pas des mesures de vitesse sur un téléphone physique. Aucun observateur de watchdog n’a été installé dans ce dernier démarrage. Aucun téléphone physique ni nouvelle installation Alpine sur ARM64 n’est couvert par ces deux passages.

Pour rejouer les deux passages sur une image vierge compatible (application et APK d’instrumentation release signés avec la **même clé**), installer les deux APK, puis :

```sh
RUNNER=com.nemesis.apk.test/androidx.test.runner.AndroidJUnitRunner
TEST='com.nemesis.apk.ReleaseAcceptanceTest#nativeArm32Alpine'
adb -s "$SERIAL" shell am instrument -w -r -e releaseSandbox true -e class "$TEST" "$RUNNER"
adb -s "$SERIAL" shell am force-stop com.nemesis.apk
adb -s "$SERIAL" shell am instrument -w -r -e releaseSandbox true -e expectInstalled true -e class "$TEST" "$RUNNER"
```

Exiger la preuve `completed, verified, selected; PTY armhf` **et** `OK (1 test)` dans chaque sortie. N’utiliser ni compte ni appareil personnel pour cette recette.

## Intégration NemApi dans l’APK Intel

Test Android 8.1 (API 27), AVD vierge distinct de la démo, avec trafic sortant bloqué en IPv4 et IPv6 **avant** le démarrage. Sur l’APK release Intel installé : moteur NemApi par défaut, sélection `OFF` sans ouverture, puis sélection de NemApi sur la seule page `about:blank`. L’API `/v1/models` répond `200` avec l’autorisation locale et refuse l’accès sans elle. Après arrêt et reprise du moteur intégré, le client Python récupère le bon port et `/v1/models` répond à nouveau. Test instrumenté : `OK (1 test)`. Aucun test de complétion distante n’est impliqué.
