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

Le gestionnaire de paquets du téléphone Android 11 ARM32 (noyau `armv7l`, `zygote32`) a installé l’APK final : `versionCode 21`, `0.1.0-beta.17`, ABI `armeabi-v7a`. Le SHA-256 du `base.apk` installé correspond à l’empreinte ci-dessus. Lors d’un premier essai d’instrumentation sur ce binaire, **le système Android** a redémarré ; le runner a signalé `INSTRUMENTATION_ABORTED: System has crashed.` Ce message n’établit pas un crash de NEMESIS.

Avant la renumérotation, une candidate avec les mêmes sources applicatives avait installé Alpine et rouvert le même volume après arrêt forcé, avec `PTY armhf` et `OK (1 test)` aux deux passages. Les fichiers natifs, le code applicatif embarqué et les assets NemApi ont été comparés à la beta.17 ; les seules variations du paquet de dépendances Python sont les horodatages des `.pyc` et leur empreinte de conteneur. Ces résultats ne remplacent pas la recette du binaire final. La préversion reste en brouillon jusqu’à cette recette.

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
