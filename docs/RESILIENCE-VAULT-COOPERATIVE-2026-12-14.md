# Liaison coopérative locale — recette, non activée

Suite de PR #9 et du code RV (export périodique public-key-only). Deux gates
`VaultBridgeGates.EXPORT_READY` et `ERASE_READY` restent fausses. Ne pas publier
ce fork comme prêt pour les communications sensibles ou comme APK validée.

## Export régulier

Le JobScheduler du coffre (6 h, 24 h, 7 j) demande un **nouveau** ZIP au client
SimpleX. Pas de lecture directe de la base par le coffre, pas de ZIP dans un
dossier public, pas de mot de passe transmis. Le client vérifie consentement
persistant, application en arrière-plan, chat explicitement arrêté, état natif
arrêté, absence de changement de base, base chiffrée et phrase secrète récupérable,
absence de remote host connecté. Si le chat est actif, l'export est refusé et le
coffre laisse la tentative non confirmée (nouvel essai planifié). Ce lot ne
force pas l'arrêt ni le redémarrage d'un chat actif ; il faut une coordination
transactionnelle du moteur, des appels et des changements UI avant de le faire.

Le chemin strict existant crée le ZIP dans un répertoire de tentative privé.
Si l'archive est complète et les conditions toujours valides, le client ouvre
un descripteur Android en lecture seule, supprime le nom/tentative avant
transmission, puis ferme son descripteur. Le coffre reçoit les octets via
Messenger/Binder et chiffre dans son pipeline streaming ; annulation ferme
les descripteurs et demande annulation de la tentative. Pas de fallback vers
un ancien ZIP manuel. Le balayage au démarrage conserve son rôle. Un crash
du moteur ou une annulation tardive nécessitent les tests physiques ; l'état
UI et natif relus ne constituent pas encore un verrou transactionnel complet.

## Identité IPC

Service et activité de configuration du fork portent la permission de
signature `org.lepotager.resiliencevault.permission.SIMPLEX_COOP`. Chaque
message est vérifié par UID Android et même signature, avec nom exact de
l'application RV (release/debug) et refus d'UID partagé. Les réponses sont
vérifiées symétriquement. Le protocole version 1 n'est qu'un contrat Binder
local, pas un protocole crypto. Aucun endpoint réseau, SMS, intent de lien,
accessibilité, accès large au stockage ou nouveau composant exporté côté RV.

Ce lot vise le package fork `chat.simplex.app` signé avec la même clé de
distribution que RV ; **ne jamais installer par-dessus SimpleX officiel
avec une signature différente**. Pour un package parallèle, auditer le
suffixe, les autorités et les ressources puis adapter les deux allowlists.
Ne pas distribuer les deux APK avec un certificat de debug.

## Réinitialisation d'urgence (choix explicite de perte possible)

Le propriétaire ouvre les réglages de liaison depuis RV, lit l'avertissement
et confirme via le verrouillage système Android. L'armement d'urgence de
10 minutes, à usage unique, reste seulement en mémoire, donc disparaît au
reboot ou à la mort du processus. Révocation accessible à tout moment. Un
second choix distinct dans RV inclut le fork dans son bouton local. Aucun
armement sur simple requête IPC.

Après destruction des clés RV, **seul un clic local explicite**, jamais la
reprise automatique ni un SMS, peut transmettre la demande. Le client
consomme l'armement et écrit durablement son intention avant d'appeler
`ActivityManager.clearApplicationUserData()` sur **sa propre application**.
Ce mode est intentionnellement distinct de la future suppression
conditionnée à une preuve de restauration de la génération exacte : il
peut perdre des modifications récentes et supprime aussi identité locale,
préférences et clés du fork. Il n'efface pas une autre installation, des
archives partagées, des correspondants ou le stockage de récupération
indépendant. Il ne désinstalle pas l'application et ne prouve pas
l'effacement physique de la flash. Android peut tuer le client avant toute
réponse ; un acquittement positif prouve seulement la demande système.
Le coffre journalise une intention puis affiche refus/non-confirmé, jamais
« effacé ». Aucune réémission automatique après une intention ambiguë.

Référence API officielle :
https://developer.android.com/reference/android/app/ActivityManager#clearApplicationUserData()

## Recette indispensable avant ouverture des gates
- Même signature et faux UID, autre paquet, version erronée, mauvaise identité,
  révocation, client indisponible ; vérifier la protection de signature réelle.
- Toutes les préconditions d'export, chat actif/refus, arrêt explicite,
  clé aléatoire initiale refusée, export partiel, taille, disque plein, processus
  tué, annulation et absence de fichiers temporaires hors namespace.
- Tester sauvegardes et restauration sur deux appareils avec données factices.
- Tester l'effacement seulement sur installations de test : pré-armement,
  refus credential, expiration, replay, double appel, process mort, reboot,
  interruption entre intention et clear, appels concurrents, retour false,
  effacement local effectif et survie des copies hors appareil.
- Revue indépendante de la concurrence avec démarrage/migration/import et
  état du moteur, du code natif, du stockage et des permissions Android.

Les tests unitaires couvrent toutes les combinaisons de préconditions,
l'expiration, la révocation, la consommation et le redémarrage. Aucun essai
destructif sur des données réelles.

Validation indépendante de Gradle : `bash tools/vault-bridge/test-policy.sh` compile et exécute le code de politique Java réel, sans dépendance Android ni Maven. Le test couvre notamment les 64 combinaisons de critères et 16 consommateurs concurrents de l’autorisation à usage unique.
