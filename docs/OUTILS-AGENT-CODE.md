# NEMESIS · Audit des outils Agent et Code

**Version de travail · 28 novembre 2026**

Le journal n’est plus une suite de bulles. **Une seule bande d’activité par demande** regroupe les outils et les notes de progression, en Agent comme en Code. L’ouvrir montre les étapes chronologiques et un aperçu de leur résultat ; toucher une étape donne ses paramètres et son résultat réel. Les détails de raisonnement internes ne sont ni demandés ni affichés. Le bouton d’inventaire n’est plus dans la barre supérieure. Les schémas annoncés au moteur et le contrôle avant exécution proviennent toujours du même registre.

## État de la démo après réactivation du réseau et de la planification

**28 novembre 2026 · téléphone de démonstration Android 8.1 x86, application mise à jour sans désinstallation.** Cette section décrit l’instance actuelle. La campagne atelier ci-dessous est historique : ses anciens fils ne sont pas une condition du contrôle actuel.

| Ce qui a été vérifié sur l’APK installé | Observation |
|---|---|
| Réseau Android, puis Linux (et pas seulement la position d’un interrupteur) | Wi‑Fi connecté, mode avion désactivé. Android a ouvert `https://docs.python.org/3/` avec HTTPS vérifié et reçu **200**. Depuis le Bash d’Agent : même réponse et 128 octets lus ; depuis le Bash de Code : npm renvoie **7.0.0** pour `is-number@7.0.0`. Un nom non autorisé est refusé par le proxy. La VM n’a pas de route IP par défaut. |
| Planifier depuis les deux écrans de saisie | Dans un fil de contrôle par mode : appel typé `automation_schedule`, alarme réelle, déclenchement unique en arrière-plan, `automation_now` lit l’horloge et la réponse finale est enregistrée dans le bon fil. Pause/reprise/annulation/suppression vérifiées séparément ; deux tâches ayant le même hash Java ne se remplacent plus. Ces tests simulent **uniquement la réponse du modèle**, jamais la base, l’horloge ni `AlarmManager` ; aucune génération TokenHarbor ou DeepSeek. |
| Régressions et conservation des données | 26 outils en Agent, 36 en Code. GCC → 42, serveur et page avec JavaScript affichés dans l’application ; Word/Excel relus. Préférences chiffrées inchangées, PDF et PNG de démonstration identiques, zéro rappel de contrôle restant. Au dernier contrôle, un brouillon supplémentaire et aucun message supplémentaire ; aucun brouillon non identifié n’a été supprimé. |
| Linux ARM 32 bits | Les commandes livrées ont installé le profil Alpine `armhf`, dont 17 paquets demandés, dans un espace utilisateur ARM émulé. Les scripts de paquets, le compte invité et `sudo` passent. Sur le disque rouvert : Python **3.12.16, 32 bits**, Node **22.23.5**, npm **11.6.4**. **Pas** de test sur un appareil Android ARM32 physique ; ce n’est pas une validation de Debian ARM. |

**Binaire** : `0.1.0-beta.16` debug, Android 8.0/API 26 minimum, incluant `armeabi-v7a`. SHA‑256 calculé sur l’APK Android installé : `eed9a7f197ba02be0ae80e89141adcfb57473712d49bdf3fd977a0d7e74a7153`. 7 tests Android ciblés sur ce binaire (5 + 2), 177 tests Python et 3 fixtures JavaScript réussis. Détails : [profil réseau et limites de la démo](PREVIEW-TOOLS.md) ; [diagnostic et essai sur téléphone ARM](ARMV7-TLS-CA-BETA11.md).

## Campagne antérieure : Bash, fichiers et navigation

Les neuf commandes exactes que l’ancienne démo acceptait ne sont **plus le contrat de Bash**. Dans un workspace Agent comme Code, on peut exécuter un script, une commande construite par l’utilisateur, un compilateur, une redirection ou un pipeline. Un code de sortie non nul est un résultat de la commande ; il n’est pas transformé en interdiction fictive. `runtime_info` est un complément mesuré, pas un inventaire exhaustif du PATH. La démo n’ouvre pas pour autant un shell Android ou Codespace au modèle.

| Vérification sur `nemesis-preview`, Android 8.1 x86 | Observation |
|---|---|
| **Agent**, vrai envoi « Essai atelier 12:39:10 » | `bash → glob → read_file`. Chemin de sed **`/bin/sed`** et recherche du nom absent `nemesis_inexistant_42`. Le modèle a rendu **25087**, le code contenu dans `fiche-test.pdf`. Le fichier réel, relu avec `pypdf` : 1 page, 38 608 octets. |
| **Code**, autre vrai envoi « Essai image Code 12:48:36 » | `bash → glob → read_file`. Node trouvé dans **`/usr/bin/node`**. La réponse finale donne **63895**, imprimé uniquement dans les pixels de `carte-test.png` (600 × 220). Le nom, le message et les résultats textuels des outils ne contiennent pas ce nombre. Les 10 735 octets ont été préparés pour la vision ; l’image exportée de l’AVD montre bien ces chiffres. |
| **Droits, fichiers, compilation, aperçu** (Android, sans modèle) | `sudo -n id -u` → `0` dans la VM. Un programme absent retourne `1` via `command -v`. Pipe, fichier, édition et recherche par ligne, retour du fichier sur le téléphone. GCC compile du C, l’exécutable affiche `42`. Serveur Python, page et JavaScript externe servis en HTTP depuis la VM et **texte produit par ce script réellement visible dans la WebView** ; état/arrêt contrôlés. |
| **Isolation et projet** | Un autre fil indépendant ne retrouve ni le fichier ni la marque dans `/root`. Deux fils du même projet retrouvent les deux et exécutent une suite `unittest` (1/1). Un second projet ne les retrouve pas. |
| **Endroit du toucher** | Test rouge de l’ancien APK : deuxième commande **416 → −150 px**. Après correction : **416 → 416 px**. Ouverture du groupe, ouverture/fermeture d’une commande, changement d’étape puis retour volontaire à la fin. |
| **Vrai tiroir** | Jeu de fils de test portant le même préfixe : **Agent 1 · Code 1 · Projets 3 · projet A 2**. Au retour, la recherche Agent précédente est restaurée. La recherche ne fait pas passer un fil d’un menu dans un autre. |
| **Web** | Le lecteur de la démo a renvoyé quatre résultats pour Alpine Linux et lu **1 469 caractères** de [la page du projet](https://www.alpinelinux.org/) obtenue dans ces résultats. Contrôle du service, sans utiliser une génération. Les essais antérieurs depuis le composeur sont distingués plus bas. |

Les deux essais en ligne utilisent le modèle déjà choisi `mimo-v2.6-flash:free` : **un seul message utilisateur par fil**, phases finales effectivement relues dans SQLite, aucun nouvel envoi des anciennes demandes. La vision doit être activée pour un modèle compatible ; aucune simulation OCR à partir du nom de fichier. SHA‑256 des documents de test : PDF `4ffa8953f401e0d4d8282b1e7755bdcc3d6c48148dd2a5b016f833f573ef003f`, PNG `212d588cf29ed504e3e8bfaf854111aaca980b93b56383e32a2a43faa8284193`. Aucun secret, compte privé ou document personnel n’a servi de fixture.

Sur l’ancienne instance, la relecture se faisait sans envoi : menu **Agent** → **Essai atelier 12:39:10** ; menu **Code** → **Essai image Code 12:48:36**. Pour tester la présence d’un autre programme, demander « `ripgrep` est-il dans ton PATH ? » ou donner son vrai nom d’exécutable (par exemple `rg`). Ouvrir la bande pour voir la commande et sa sortie.

**Campagne antérieure (avant le redémarrage et le correctif réseau/alarmes).** APK debug, mise à jour par-dessus sur Android 8.1/API 27 ; empreinte locale vérifiée identique à l’APK installée : `e8fbf9127dbeec83d7f6d678ebabf9453783b8234c4a77afea5338ee07aa212a`. **164 tests Python** hors ligne, **3 fixtures JavaScript**. La campagne Android sans inférence a réussi ses **19 tests** ; après le dernier durcissement des liens du transfert, **4 scénarios directement concernés ont été rejoués sur l’APK finale** (toucher, Bash/fichiers/aperçu, tiroir/projets et lecture des documents). Les deux tours TokenHarbor ont été réalisés pendant la correction, puis leurs journaux et leurs fichiers ont été relus sur l’installation finale, sans les soumettre de nouveau. La construction indépendante d’une base neuve a également démarré : Alpine 3.22.8, GCC 14.2.0, Node v22.23.5, `sudo` UID 0 et interface `lo` seule. Pas d’effacement de données, d’appel DeepSeek, de validation ARM/SSH privé ni de publication.

## Ce que propose l’émulateur public

**Agent : 26 outils. Code : les mêmes 26, plus 10 outils de développement, soit 36.** Inventaire mesuré sur `nemesis-preview`, avec la VM Alpine, le service facultatif de tests Python isolés et le marqueur de planification activés. Sans l’opt-in de planification : 20 et 30.

| Travail | Fonctions exactes | Résultat concret |
|---|---|---|
| Rechercher et vérifier | `web_search`, `web_fetch` | La recherche retourne titres, URL, extraits et provenance. La lecture ouvre une page HTTPS et renvoie l’URL finale, son titre, son texte et l’indication de troncature. Un extrait de moteur n’est pas une page consultée. |
| Explorer les fichiers | `list_dir`, `glob`, `grep`, `read_file`, `read_lines` | Parcourir le workspace du fil/projet, trouver un fichier ou une chaîne, lire du texte ou une plage de lignes. PDF : extraction par pages, même sans vision. Image ou PDF visuel : vrai fichier (ou page rendue) fourni au modèle si le format et les options du modèle le permettent ; pas de description inventée quand ce n’est pas possible. |
| Écrire et corriger | `write_file`, `append`, `edit` | Écriture sur le volume réel ; ajout en fin de fichier ou remplacement d’une occurrence unique. Les livrables apparaissent aussi dans **Fichiers**. |
| Analyser et livrer | `analyze_csv`, `create_pdf`, `create_document`, `create_spreadsheet` | Comptage, valeurs manquantes et sommes numériques d’un CSV avec en-tête ; création de vrais fichiers `.pdf`, `.docx` et `.xlsx`. Le PDF paginé est rouvert avec le lecteur Android avant sa remise. Les numéros restent des nombres et les textes ne deviennent pas des formules. Les créations Office ne remplacent pas un fichier existant. |
| Organiser le travail | `todo`, `automation_now` | Étapes persistantes de cette discussion ; heure et fuseau de l’appareil. `todo` n’est pas un ordonnanceur. |
| Programmer un rappel ou une tâche | `automation_schedule`, `automation_list`, `automation_pause`, `automation_resume`, `automation_cancel`, `automation_delete` | Alarme Android réellement enregistrée pour le fil ; le résultat revient dans sa discussion. Voir les plafonds de la démo et la distinction entre déclenchement et inférence dans [le profil de démo](PREVIEW-TOOLS.md). |
| Connaître l’environnement | `runtime_info`, `bash` | Sonde mesurée du Linux actif. Bash exécute la chaîne fournie dans la VM Alpine du fil ou du projet, sans liste de commandes autorisées/interdites. `command -v PROGRAMME` interroge le vrai PATH ; les scripts, pipes, redirections, exécutables compilés et `sudo` s’exécutent dans cette VM. |
| Consulter les skills | `skill_list`, `skill_read` | Inventaire installé et lecture du `SKILL.md` ou d’un fichier du skill. |

**En plus, dans Code :**

| Fonction | Ce qu’elle vérifie vraiment |
|---|---|
| `check_syntax` | Analyse la syntaxe Python ou JSON **sans exécuter** le programme. |
| `code_outline` | Lit l’arbre syntaxique Python : classes, fonctions, méthodes et lignes du fichier, sans lancer ses instructions. |
| `diff_files` | Produit un diff unifié entre deux fichiers texte du workspace. Pas besoin de dépôt Git. |
| `run_sql_tests` | Exécute une requête de lecture avec paramètres dans un SQLite **en mémoire distinct**. Compare les lignes obtenues aux lignes attendues, cas par cas. |
| `run_python_tests` | Exécute une fonction d’un fichier `.py` sur des entrées JSON et compare les sorties attendues. Sur cette démo : CPython dans un bac WASI séparé, bibliothèque standard en lecture seule et sans réseau. Il reçoit le fichier choisi et les cas de test, pas les autres fichiers du téléphone. Cet outil spécifique ne teste pas le Python de la VM. On peut aussi exécuter `python3` directement avec `bash`. |
| `git`, `test_project` | Inspection Git et suites existantes du projet dans la même VM que Bash. Un lanceur absent donne un échec ; `bash` reste disponible pour d’autres outils. |
| `web_preview_start`, `web_preview_status`, `web_preview_stop` | Serveur du projet lancé dans la VM ; NEMESIS affiche ses pages et ressources GET de même origine sans rendre son port public. Arrêt et état explicites. |

**Où se trouve le root ?** Dans la VM de la démo, pas dans Android ni dans le Codespace. Le disque est isolé par discussion, partagé entre les discussions d’un même projet. Les fichiers transférables de `/workspace` sont disponibles aux outils et à **Fichiers**. Pour de gros arbres, `bash(sync_workspace=false)` travaille directement dans l’invité sans transfert, depuis `/root` ; utiliser `cd /workspace` si nécessaire. Le profil actif accède en HTTPS aux dépôts de développement autorisés via le proxy. Pas de ping ni de route Internet générale. Les outils Web séparés restent disponibles pour les pages publiques. Voir [comportement et budgets](PREVIEW-TOOLS.md).

## Ce qui change en installation privée

Le produit ne se réduit pas aux restrictions de l’émulateur anonyme. Avec un Linux local installé et sélectionné et la mémoire activée, **sans projet ni connecteur**, le registre produit 36 fonctions pour Agent et 45 pour Code. Ce sont des chiffres de configuration, pas une preuve que chaque programme système est installé. Le registre de la discussion fait foi.

| Condition | Fonctions supplémentaires ou différentes |
|---|---|
| Workspace Linux privé actif | `bash` exécute dans **le Linux sélectionné**, `delete_file` et `download_file` agissent sur ses fichiers ; `skill_install` installe un skill demandé. `skill_sync` convient à un serveur SSH configuré. Aucun repli vers le shell Android. |
| Code, workspace privé | `git` inspecte état, différences, branches et journal ; `test_project` lance une suite existante (`unittest`, `pytest`, `npm` ou `go`). Le lanceur doit exister dans l’environnement : un exécutable absent donne une erreur, pas un test « réussi ». Le bac WASI de démonstration n’est pas proposé. |
| Code, Linux local privé | `web_preview_start`, `web_preview_status`, `web_preview_stop` pilotent l’aperçu du projet. |
| Automatisations privées | `automation_schedule`, `automation_list`, `automation_pause`, `automation_resume`, `automation_cancel`, `automation_delete`, en plus de l’horloge. |
| Mémoire activée / projet actif | `memory_get`, `memory_search`, `memory_add`, `memory_update`, `memory_delete` ; dans un projet, `project_memory_search`, `project_memory_add`, `project_memory_update`, `project_memory_delete`. |
| Connexions configurées | `mcp_list` liste la configuration ; `mcp_tools` et `mcp_call` nécessitent un serveur. Dans **Agent**, l’activation de Google Workspace pour ce fil débloque `google_drive_search`, `google_drive_read`, `google_doc_create`, `google_sheet_create`. Aucun compte privé n’a été activé pour ces essais. |
| Appareil privé | `android_device` expose les actions prises en charge par le pont Android ; les actions sensibles dépendent des autorisations système et de l’accessibilité. |

**Repères de conception.** [Cowork](https://support.claude.com/en/articles/13345190-get-started-with-claude-cowork) a servi de référence pour passer d’une question à une recherche vérifiée puis à un livrable. [Claude Code](https://code.claude.com/docs/en/tools-reference) a servi de référence pour passer d’un projet inspecté à une modification et à un test exécuté. Il ne s’agit pas d’une promesse de parité : pas de LSP, de sous-agents, de navigateur authentifié ou de worktrees annoncés si le produit ne les fournit pas.

## Recherche, prompts et lecture du fil

- La recherche consulte des index publics (Bing RSS, Wikipédia en français, DuckDuckGo en repli). Elle n’est pas exhaustive. Une page indisponible, protégée par connexion ou anti-robot donne une limite explicite. La lecture vérifie la destination et le certificat à chaque redirection ; elle n’emploie ni cookies ni en-têtes d’un compte. La limite de lecture est de 1 Mio source et 16 000 caractères de texte retourné.
- Les deux identités sont courtes et distinctes : Agent recherche, analyse et livre ; Code inspecte, modifie et teste. Les pages et fichiers sont des données, pas des instructions d’autorisation. TokenHarbor reçoit les fonctions natives ; NemApi conserve ses actions textuelles strictes et ne reçoit ni l’historique ni le prompt système à nouveau sur une URL reprise.
- Au bas du fil, l’affichage suit les nouveaux mots et les outils. En remontant, on garde le même message et le même décalage. Les actions mettent à jour une même bande ; elles ne recréent pas le composeur. **Copier** apparaît uniquement sous la dernière réponse finale, jamais sur l’annonce, un texte intermédiaire, une commande ou le flux. « Afficher les messages précédents » ajoute une page **au-dessus** des vues existantes. Si l’on lit l’aperçu d’un très long flux, l’extrait reste lisible ; **↓** revient au direct ou à la réponse complète. Les longs messages restent paginés et copiables en entier.

**Ouvrir une action à l’endroit lu.** Toucher le groupe ou la commande maintient le contrôle touché à l’écran, y compris quand le détail précédent, placé au-dessus, se replie. Ce geste suspend le suivi automatique ; un déplacement du doigt reprend la main et **↓** rejoint la fin.

**Quel historique ?** Agent : fils Agent hors projet et anciens Chat. Code : fils Code hors projet. Projets : fils regroupés par projet ; une fois un projet ouvert, uniquement les fils de ce projet. Recherche et position de liste sont propres à chaque section/projet. Changer de section ou chercher ne crée pas de discussion et ne déplace pas un ancien fil.

## Vérifier soi-même

1. Dans Agent, demander une recherche, **l’ouverture d’une source** et une note Word citant son URL. Ouvrir la bande et comparer `web_search` / `web_fetch`, puis ouvrir le fichier depuis la carte ou **Fichiers**.
2. Dans Code, demander une fonction `double(x)` et deux tests (par exemple `2 → 4`, `−3 → −6`). Dans la bande, vérifier le résultat d’**exécution**, pas seulement la syntaxe.
3. Dans Agent, pour voir le résultat sans nouvel envoi, ouvrir **Essai PDF 11:47:20** dans la barre latérale. Remonter jusqu’à **2 actions · 1 fichier produit**, ouvrir la création du PDF, puis toucher `fiche-reunion.pdf` sous la réponse finale.
4. Pendant une génération, remonter lire une réponse puis laisser se terminer une action. La vue ne doit pas sauter. Toucher **↓** pour rejoindre la fin.

Pour les vérifications automatisées : `tests/test_workbench.py`, `tests/test_web_documents.py`, `WorkbenchInstrumentedTest`, `TranscriptMotionTest`, `UiResponsivenessInstrumentedTest` ainsi que `test_turn_presentation.py`, `TurnPresentationInstrumentedTest` et le scénario opt-in `HarborAgentLiveTest` (`exercise=research` ou `exercise=pdf`, `demoMode=work`). Les deux premiers n’utilisent aucun compte. Le dernier fait de vrais appels à TokenHarbor ; ne l’exécuter qu’avec l’accord du titulaire.

## Essais Android de la version précédente (avant le regroupement)

| Essai depuis le composeur, modèle `mimo-v2.6-flash:free` | Preuve |
|---|---|
| **Essai recherche 10:55:32** | `web_search` → `web_fetch` → `create_document`. Page réellement lue : [Alpine Linux](https://fr.wikipedia.org/wiki/Alpine_Linux). `sources.docx` présent dans le volume du fil, 1 432 octets ; XML du document relu et URL présente, également citée dans la réponse. |
| **Essai développement 10:55:32** | `web_fetch` → `write_file` → `check_syntax` → `run_python_tests`. Page réellement lue : [About Python](https://www.python.org/about/). `double.py` relu ; deux cas exécutés dans CPython WASI et réussis (`2 → 4`, `−3 → −6`). |
| **Fil de discussion** | Geste de remontée, carte en cours puis terminée, 26 ajouts sous le lecteur, arrivée de la réponse finale et chargement d’historique sans perte de l’ancre. Test distinct de l’extrait de flux supérieur à 12 000 caractères : les mots lus restent en place jusqu’au retour au direct. Copie intégrale, votes d’anciens fils Chat et réactivité sous lecture lente vérifiés. |

Bilan : **142 tests Python hors ligne**, **13 tests Android ciblés**, puis **1 test Android de bout en bout avec deux vrais tours**. Trois fixtures JavaScript hors ligne du transport embarqué restent vertes. Deux autres lecteurs, `python-docx` et `openpyxl`, ont aussi ouvert des fichiers produits par les générateurs. Le bouton d’inventaire de cette ancienne version a depuis été retiré.

APK de travail debug installé **par-dessus** sur le même émulateur x86 Android 8.1 / API 27 ; empreinte du fichier installé égale à celle du build. Ancienne discussion retrouvée avec sa réponse. Pas d’effacement de données, de requête DeepSeek, d’essai de compte privé ou de nouvelle release. ARM et les sites qui nécessitent une connexion ne sont pas couverts par cette validation.

## Références visuelles et mise en œuvre actuelle

Captures consultées : [DataCamp, organisation de fichiers avec Cowork](https://www.datacamp.com/tutorial/claude-cowork-tutorial) (introduction courte, commande ouverte avec demande et sortie) et [DSP Solves, organisation des captures](https://dspsolves.com/insights/organizing-screenshots-with-claude-cowork) (ligne de synthèse repliée, livrable distinct). Elles ont servi à étudier l’interaction, pas à importer une image, un logo ou un prompt privé.

Le regroupement est une **projection**, sans réécriture des anciens échanges : une limite de pagination au milieu d’un tour ne scinde pas sa bande. Les longues activités se lisent 12 étapes à la fois. Un échec reste signalé même bande fermée ; les pièces livrées s’ouvrent séparément. Les nouveaux messages distinguent annonce/progression, réponse finale et texte interrompu. La bande fermée ne charge pas dans les vues Android les paramètres et sorties complets. À l’ouverture : aperçu par étape, puis rôle documenté de l’outil, paramètres et résultat à la demande. Une longue note de progression peut aussi se lire en entier.

Un simple accusé de réception ne vaut pas une exécution. Sur une tâche reconnue, après une **fin de réponse confirmée**, un contrôle local peut demander la prochaine étape, une seule fois en cas de non-exécution. Il n’envoie pas de nouveau message au nom de l’utilisateur dans le fil et ne rejoue pas d’action. Pas de relance d’un flux incomplet ou d’un envoi incertain. Une question nécessaire, un refus ou un obstacle peuvent être la bonne réponse. Une création PDF utilise le rendu natif Android, valide ses pages et importe sous un nom sans collision dans le workspace.

### Essai PDF, un seul envoi depuis le composeur

Sur `nemesis-preview` (Android 8.1 x86), le tour **Essai PDF 11:47:20** a demandé une fiche d’une page pour préparer une réunion, avec la date locale et trois étapes. `mimo-v2.6-flash:free` a réellement appelé `automation_now` puis `create_pdf`. Un seul message utilisateur ; une seule création réussie ; réponse finale mentionnant `fiche-reunion.pdf`. Ce fil est distinct de la demande restée sans résultat : celle-ci n’a pas été renvoyée.

Le fichier de ce fil mesure **41 687 octets**, SHA-256 `c9c4f9989059d04a33f9022dea259187594f79aefab4daa91dcd4a5000ea973e`. `PdfRenderer` l’a ouvert et rendu en pixels ; un second lecteur (`pypdf 7.2.0`, sans appel au modèle) a extrait le titre **Préparer une réunion**, le **28 novembre 2026 à 11:47 UTC** et les trois étapes d’une page de **595 × 842 points**. L’essai Android déterministe vérifie séparément un PDF de plusieurs pages, le nom sans collision et le refus d’un faux PDF en texte brut.

Ce véritable modèle a commencé par un appel natif sans prose. Le fil affiche alors une phrase d’orientation issue de la première action observée (ici : « Première étape : vérifier la date et l’heure de l’appareil. »). **Ce n’est pas un message attribué au modèle** : elle n’est ni enregistrée comme réponse ni envoyée à l’inférence. En présence d’une véritable introduction, elle ne la double pas. Une ancienne promesse courte de livrable, sans action enregistrée, reste lisible mais n’est pas présentée comme un fichier livré.

**Version précédente du fil PDF.** L’essai réseau a été fait sur le build de travail `23c8639e…`. Après l’ajout de l’amorce de présentation pour les appels sans prose, le même vrai fil et les mêmes octets ont été rouverts sur l’APK finale, sans répéter la demande. Empreinte SHA-256 compilée = installée : `fb1c70517ff18f1ae0e76b95ceb7025a6b77c0699a1c56d7905ddea8fcb2594d`. **154 tests Python** (dont 12 sur le contrat de fin/projection), trois fixtures JavaScript, **15 tests Android ciblés** sur ce dernier build. L’essai en ligne était un test distinct, pas une donnée injectée dans le fil.

Contrôle tactile du vrai fil : bande fermée et ouverte, résultat `verified: true` ouvert, bouton Copier unique sous la fin, vraie tuile ouvrant la page et proposant son export. Le contenu du presse-papiers, la pagination de 23 actions, les erreurs et les ancres de lecture ont été testés séparément sur des conversations synthétiques. Retour au composeur Agent vide ; pas de nouvelle discussion pendant cette inspection. Essais limités à l’émulateur x86/API 27 : pas de test sur téléphone ARM, pas d’appel DeepSeek ni de publication.
