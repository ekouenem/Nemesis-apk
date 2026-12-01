# NemApi intégré à NEMESIS Android

Ce dossier documente l'adaptation mobile de NemApi intégrée à l'application NEMESIS Android. L'interface
principale de NEMESIS est native ; NemApi fournit le pont local vers une session web DeepSeek ouverte
dans la WebView de l'application.

Le dépôt principal [NemApi](https://github.com/teteekoue/NemApi) reste le projet de référence pour le
proxy FastAPI et l'extension Chromium. L'intégration Android a son propre cycle de construction et ne
reprend pas automatiquement toutes les fonctions du proxy principal.

## Fonctionnement

```text
Moteur NEMESIS ──► API locale NemApi ──► WebView ──► session web DeepSeek
```

Le serveur local écoute sur `127.0.0.1:8090` et expose une API compatible OpenAI. Le runtime conserve
l'URL de conversation associée à la session afin de poursuivre le fil sans renvoyer automatiquement
tout l'historique à chaque requête.

Pour `/v1/chat/completions`, le champ `nemesis_session` peut demander une nouvelle conversation avec
`{"fresh_chat": true}` ou reprendre une URL avec
`{"conversation_url": "https://chat.deepseek.com/a/chat/s/…"}`. La réponse communique
`nemesis_session.conversation_url` et `url_captured` ; en SSE, l'événement `nemesis_session` précède
`[DONE]`.

La connexion au compte fournisseur est faite manuellement dans la WebView. NemApi n'embarque pas le
modèle et ne contourne pas les contrôles de connexion ou de sécurité du fournisseur.

## Sécurité

L'API est destinée à la communication locale de l'application. Elle n'assure pas à elle seule une
authentification entre les applications Android ; ne redirigez pas le port vers un réseau public ou
non fiable. Les prompts transmis au modèle sont soumis aux conditions et règles de confidentialité du
fournisseur.

## Développement

Avec le JDK et Android SDK configurés, les tests ciblés et l'application de débogage se construisent
avec :

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Les modifications de l'intégration doivent préserver les sessions, l'état local et les mécanismes de
reprise. Les tests instrumentés ou les essais avec un vrai compte fournisseur doivent être distingués
des tests synthétiques ; ne lancez pas de requête réelle sans autorisation.

## Licence

L'adaptation NemApi incluse dans NEMESIS Android est distribuée sous licence **MIT** ; voir
[`LICENSE-UPSTREAM`](LICENSE-UPSTREAM). Les bibliothèques et ressources tierces conservent leurs
licences propres, référencées dans les notices du dépôt principal.
