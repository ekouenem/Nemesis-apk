# Validation — beta.16.1

## Binaire

`com.nemesis.apk`, code 20, API 26 à l’installation, cible 28. Les trois APK sont issus de `:app:assembleRelease` (non débogables). Empreintes SHA-256 :

```
d6ae79b553745ec3a35306f5d874f0a347d0dd10d46860a0011ce9ab4d73d4d0  NEMESIS-v0.1.0-beta.16.1-arm64-v8a.apk
1d1ad92afc074f6541f7c991272331d5d5446c10ec3425831bee7e324eb75cee  NEMESIS-v0.1.0-beta.16.1-armeabi-v7a.apk
c708fe5ccf3af82fa9c2a975b838a291da9531763bf34ece44611c427e99639d  NEMESIS-v0.1.0-beta.16.1-x86.apk
```

## NemApi

Comparaison au tag `v0.1.0-beta.16` : aucun diff suivi et aucun fichier nouveau dans `nemapi/` ou `nemapi-embedded/`. Les assets du module dans chacun des trois APK correspondent octet par octet aux sources. Les cinq classes de tests autonomes et `PacingTest` du module intégré ont été exécutés ensemble (15 tests réussis). `test-hook.js`, `test-continue.js` et les fixtures DOM, readiness et pièces jointes ont réussi. NEMESIS a sa propre logique de sélection du moteur : ne pas confondre son intégration, les tests locaux et la disponibilité réelle du fournisseur. Aucun compte, message ou page DeepSeek n’a été utilisé.

## Android ARM32

Cible de recette : installation dans l’UID Android de NEMESIS, à partir d’un profil vierge, avec l’APK `armeabi-v7a`, activation d’Alpine, exécution des outils et réouverture. Le précédent test d’une miniracine `armhf` sous un noyau Linux ne satisfera pas ce critère. Tant qu’une telle recette n’a pas réussi, l’installation sur téléphone ARM32 **n’est pas validée**.

## Intégration NemApi dans l’APK Intel

Test Android 8.1 (API 27), AVD vierge distinct de la démo, avec trafic sortant bloqué en IPv4 et IPv6 **avant** le démarrage. Sur l’APK release Intel installé : moteur NemApi par défaut, sélection `OFF` sans ouverture, puis sélection de NemApi sur la seule page `about:blank`. L’API `/v1/models` répond `200` avec l’autorisation locale et refuse l’accès sans elle. Après arrêt et reprise du moteur intégré, le client Python récupère le bon port et `/v1/models` répond à nouveau. Test instrumenté : `OK (1 test)`. Aucun test de complétion distante n’est impliqué.
