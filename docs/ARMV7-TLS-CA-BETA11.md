# Diagnostic et build candidat ARMv7 — beta.11

## Erreur rapportée

Sur le téléphone `armeabi-v7a`, Alpine échoue pendant `apk update`, avant l'installation des paquets. La cause immédiate affichée est `tls_post_process_server_certificate: certificate verify failed`. Les `WARNING: ... Permission denied` et le code APK 4 sont les conséquences de l'index HTTPS refusé ; ce n'est pas une erreur indiquant que l'architecture ARM n'est pas prise en charge.

Le rootfs Alpine 3.22.8 `armhf` contient bien un bundle CA, identique octet pour octet à celui du rootfs `x86` inspecté (178 791 octets). Le bundle certifi inclus avec l'application est plus récent/différent (235 863 octets dans le build examiné). Cela rend un décalage du magasin CA une piste plausible, mais le message seul ne permet pas d'exclure une date/heure incorrecte sur le téléphone, un proxy TLS ou une interception/réseau.

## Correctif candidat

Avant le premier `apk update` (et également avant APT), le runtime recopie le bundle Mozilla `certifi` déjà embarqué dans l'application vers `/etc/ssl/certs/ca-certificates.crt` dans le rootfs. Le lien Alpine `/etc/ssl/cert.pem` continue d'utiliser ce chemin. La validation TLS reste activée : aucun mode `--no-check-certificate`, dépôt HTTP ou contournement de signature n'est ajouté.

Le marqueur de toolchain passe à v3 afin qu'un rootfs déjà présent soit reconfiguré avec le bundle actualisé au prochain lancement, sans supprimer le rootfs ni les fichiers utilisateur. Le build expose `-PnemesisAbis=armeabi-v7a` pour produire un APK limité à cette ABI, tout en gardant le build universel par défaut.

## Build et vérifications locales

Commande exécutée dans le Codespace :

```bash
JAVA_HOME=/usr/local/sdkman/candidates/java/21.0.13.0+2-ms \
ANDROID_HOME=/workspaces/android-sdk ANDROID_SDK_ROOT=/workspaces/android-sdk \
./gradlew --no-daemon --offline -PnemesisAbis=armeabi-v7a :app:assembleRelease
```

- 49 tests Python ciblés réussis.
- Compilation release ARMv7 réussie.
- APK contrôlée : `versionCode 14`, `versionName 0.1.0-beta.11`, ABI native `armeabi-v7a` seulement, signature identique au certificat debug de beta.10.
- Le build n'a pas été installé sur un appareil ARM réel et le téléchargement/configuration Alpine n'a pas été retesté sur le téléphone de l'utilisateur. Il s'agit donc d'un candidat à valider, pas d'une résolution déclarée.

## Si l'échec TLS persiste

1. Vérifier date, heure et fuseau automatiques sur Android.
2. Ouvrir l'URL Alpine en HTTPS depuis le navigateur du téléphone, puis essayer un autre réseau (Wi-Fi/mobile) pour repérer portail captif ou interception TLS.
3. Garder la vérification TLS activée ; ne pas contourner l'erreur en désactivant la validation des certificats.

Mettre à jour par-dessus l'application beta.10, sans la désinstaller ni effacer ses données. Cette candidate n'a pas été publiée sur GitHub ; elle est fournie séparément pour essai sur le téléphone ARMv7.
## Complément — installateur `armeabi-v7a` (28 novembre 2026)

Ce correctif conserve **Alpine 3.22.8 `armhf`** et l’empreinte de sa miniracine. `armhf` n’est pas une coquille : son index contient les 17 paquets demandés, tout comme celui d’`armv7`. Aucune archive tierce ni clé de confiance supplémentaire n’est nécessaire.

- L’ABI est prise sur le processus Android et l’ELF PRoot effectivement chargé ; ne pas télécharger un Linux 64 bits simplement parce qu’il arrive en tête dans la liste des ABI de l’appareil.
- Une cible absolue dans `/bin/sh → /bin/busybox` désigne l’arborescence **invitée**, pas Android. La reprise vérifie le shell dans cette arborescence et ne supprime pas silencieusement une installation incomplète. L’activation reste atomique, sans remplacer un volume qui existe déjà, même sur un bionic sans wrapper `renameat2`. S’il manque la primitive noyau, échec explicite plutôt qu’un remplacement non sûr.
- Sur ARM32, le téléchargement des index/paquets passe par un relais **éphémère sur la boucle locale**. Vers l’amont, le Python de l’application impose le HTTPS vérifié et le miroir officiel ; `apk` conserve sa vérification des signatures. Seules les routes des deux dépôts et de l’architecture attendue sont acceptées. Le fichier de dépôts temporaire est retiré, le fichier utilisateur n’est pas modifié. Pas de réécriture globale vers HTTP, ni `--allow-untrusted`. Sans DNS Android valides, le résolveur de l’invité n’est pas écrasé par un fichier vide.
- Conserver les permissions déclarées par les paquets. En contrôle, `--no-chown` a permis un déballage dans un namespace mono-UID **mais** a donné `04754` pour le binaire `sudo` au lieu de `04755`, interdisant son exécution par l’utilisateur invité. L’installateur livré **n’utilise pas cette option** et ne force pas des permissions plus larges à la main. Le contrôle utilisateur/`sudo` reste obligatoire avant déclaration d’installation réussie.

**Périmètre de la preuve.** Index et paquets signés téléchargés, 91 paquets au total dans l’image ARM (17 demandés par le profil), scripts d’installation, utilisateur, hostname et vérification de `sudo` exécutés dans un vrai espace utilisateur Alpine ARM via QEMU au sein d’une VM Linux jetable. Cela ne teste ni le noyau Android ARM, ni son PRoot natif, ni ses règles SELinux. L’activation atomique a séparément été testée dans l’APK Android 8.1 **x86**. Ne pas déduire de ces essais une certification de Debian ARM ou de tous les appareils ARM32.

**Essai décisif sur le téléphone concerné :** Android 8.0/API 26 minimum ; installer l’APK de même signature par-dessus la version existante, sans effacement. Dans *Environnements → Alpine*, reprendre l’installation. Vérifier ensuite `uname -m`, `python3 --version`, `node --version` et le terminal. En cas d’échec, utiliser *Journal d’installation* pour identifier l’étape (téléchargement, paquets, activation ou vérification du compte), plutôt que supprimer la distribution ; masquer toute donnée privée avant de partager un extrait.
