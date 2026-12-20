# StemNotes

Application Android (Java) : sépare un morceau en pistes (voix, basse, batterie, autre…) via l'API MVSEP, puis extrait les notes de chaque instrument choisi et les exporte en fichier MIDI.

## Structure
Tous les fichiers sont à la racine du dépôt, sauf `.github/` (workflow de compilation).

## Compiler sur GitHub
1. Créez un dépôt GitHub et envoyez-y tous ces fichiers (sans dossier, sauf `.github`).
2. Onglet **Actions** → le workflow « Build APK » se lance à chaque push (ou lancez-le à la main).
3. Quand il est vert, ouvrez l'exécution → **Artifacts** → téléchargez `StemNotes-debug-apk`, installez l'APK.

## Utilisation
1. Créez un compte gratuit sur mvsep.com et copiez votre clé API (mvsep.com/user-api).
2. Dans l'app : collez la clé, choisissez le morceau, « Séparer les pistes ».
3. Cochez les pistes voulues, choisissez le mode (monophonique pour voix/basse, polyphonique pour piano/accords), « Extraire les notes ».
4. Enregistrez le `.mid` (une piste ou toutes).

Vous pouvez aussi importer directement une piste déjà isolée (par ex. depuis MVSEP ou Vocal Remover) : l'extraction des notes marche hors ligne.

## Lecteur animé
- **Piano** : deux mains. La main gauche (bleue) joue les accords : son nom et ses notes s'affichent en haut (ex. « Do m · Do · Mi♭ · Sol »). La main droite (orange) joue la mélodie ou accompagne avec des accords ; l'indication « mélodie / accompagnement » change en direct.
- **Batterie** : analysée par détection des coups (grosse caisse, caisse claire, charleston, 3 toms, crash, ride). Le lecteur montre la batterie, deux baguettes avec leurs mains, et le pied sur la pédale de grosse caisse. Le .mid de la batterie est écrit sur le canal 10.

## Réglages MVSEP
Par défaut `sep_type = 63` (chant, basse, batterie, guitare, piano). Les types et options disponibles sont listés sur https://mvsep.com/full_api ; modifiez les champs dans l'app si vous voulez un autre modèle (ex. un séparateur avec piano).
Pour mieux isoler le piano des autres instruments, essayez `sep_type = 30` (Ensemble All-In : chant, basse, batterie, piano, guitare…) : plus lent, mais plus propre que `63`.

## Limites
La transcription est faite sur le téléphone (détection de hauteur YIN + analyse spectrale), pas avec Basic Pitch de Spotify : ce dernier demande un modèle d'IA à embarquer. Résultat correct pour voix/basse/solos, approximatif pour le piano dense ou les accords serrés.

## Séparation plus propre (v1.4)
- **Un seul modèle MVSEP** par séparation (`sep_type` des réglages, 63 par défaut) : plus d'affinage en plusieurs étapes ni de modèle de secours, donc une seule tâche en file d'attente. Si une tâche précédente est encore en cours chez MVSEP, l'app patiente au lieu d'échouer.
- Plus de « plan B » : si MVSEP est indisponible, l'app le dit au lieu d'analyser le morceau complet.
- Basse : détection dédiée (filtre passe-bas 450 Hz, plage Mi1–Sol4, notes plus longues et plus nettes) pour éviter les fausses notes dues aux fuites de grosse caisse ou aux aigus.
- Les pistes « Instrumental » (mélange) ne sont plus cochées par défaut.

## Touba
Le Touba (congas) est séparé de la batterie : vue dédiée (Touba grave à gauche, Touba aigu à droite, deux mains), carte et piste .mid à part. La batterie ne garde que grosse caisse, caisse claire, charleston et cymbales.

## Icône
Les fichiers `ic_launcher*.png/.xml` à la racine sont copiés dans `res/` au moment de la compilation (voir `build.gradle`), pour garder le dépôt sans sous-dossier.

## Bibliothèque hors ligne
- Après la séparation, les pistes sont **enregistrées automatiquement** dans `Musique/Separonsta/<titre>/<instrument>/`.
- Après l'analyse, les notes (et les paroles si générées) sont enregistrées automatiquement dans la mémoire de l'app.
- La carte « Morceaux déjà séparés · hors ligne » (accueil et onglet Pistes) liste les morceaux ; un appui rouvre pistes, notes et paroles **sans internet**. « analysé ✓ » indique que les notes sont aussi disponibles.

## Hors ligne et arrière-plan (v1.6)
- **Analyse automatique** : après une séparation, ou à l'ouverture d'un morceau déjà séparé, les pistes cochées sans notes sont analysées toutes seules (sur le téléphone, sans internet), puis enregistrées. Le morceau est ensuite prêt à lire et à jouer hors ligne.
- **L'analyse est rangée à côté de l'audio** : `Musique/Separonsta/<titre>/<instrument>/<instrument>.mid` (vrai fichier MIDI, avec le moteur et les paroles). Après une réinstallation, l'application la relit au lieu de refaire l'analyse.
- **Accès à la musique** demandé au démarrage pour retrouver les morceaux du dossier Separonsta après une réinstallation.
- **Arrière-plan** : pendant une séparation ou une analyse, une notification « en cours » s'affiche et Android n'arrête plus l'application quand on la quitte. Sur certains téléphones (Tecno, Infinix, Xiaomi…), désactivez aussi l'économie de batterie pour l'application.

## Paroles automatiques (v1.7)
- Après la séparation, l'app cherche toute seule les paroles de la piste de chant avec **LRCLIB** (paroles synchronisées ou simples, sans clé), puis **Lyrics.ovh** en secours (paroles simples, sans clé).
- La recherche utilise le nom du fichier : nommez-le **« Artiste - Titre »** pour de meilleurs résultats (sans artiste, seul LRCLIB est interrogé, par titre). La durée de la piste sert à choisir la bonne version.
- Les paroles synchronisées défilent dans le lecteur ; les paroles simples s'affichent dans l'onglet Pistes.
- Le bouton **Paroles** d'une piste relance la recherche. Si rien n'est trouvé et qu'une clé Groq est saisie (Profil), Whisper écrit les paroles à l'oreille (peut contenir des erreurs).
- Les paroles sont enregistrées avec l'analyse (hors ligne ensuite).

## Paroles dans le lecteur (v1.7)
Dans la carte **Lecteur** (onglet Pistes), à l'endroit où défilent les instruments (piano, basse, batterie, solo…), un panneau **Paroles** s'ajoute à côté : fond sombre, texte en grand, la ligne chantée en blanc et centrée, les autres en gris. Les paroles défilent toutes seules au rythme de la lecture, façon karaoké ; un appui sur une ligne saute à ce moment du morceau. Si les paroles ne sont pas synchronisées (Lyrics.ovh), le texte défile proportionnellement à l'avancement du morceau.

## Panneau Paroles séparé (v1.8)
Les paroles ne sont plus dans la carte **Lecteur** : elles ont leur **propre carte « 🎤 Paroles »**, juste en dessous. C'est un écran sombre façon vidéo/karaoké : la ligne chantée est en blanc et centrée, les autres en gris, et le texte défile tout seul au rythme de la lecture. La carte a ses propres commandes (lecture/pause, barre de progression, horloge) ; un appui sur une ligne saute à ce moment du morceau.

## Paroles en PDF (v1.8)
Dès que les paroles sont trouvées (LRCLIB, Lyrics.ovh ou Whisper), l'app crée un **PDF nommé d'après le morceau** (`<titre>.pdf`, sans les horodatages). Le bouton **Paroles** d'une piste le régénère.
- Android 9 et moins : `Musique/Separonsta/<titre>/<titre>.pdf`, avec les pistes.
- Android 10 et plus : le système interdit les PDF dans Musique, le fichier est donc dans `Documents/Separonsta/<titre>/<titre>.pdf` (même nom de dossier).

## Ralenti, voix des notes et mix (v1.9)
Dans la carte **Lecteur** :
- **🐢 Vitesse de lecture** : 0,5× · 0,75× · 1× · 1,25×. Le morceau ralentit sans changer de ton, et les notes, le piano et les paroles restent synchronisés.
- **🎚 Jouer ensemble** : une puce par piste (piano, chant, basse…). Touchez-en une pour l'**ajouter** au mix ou la **retirer**, pendant la lecture (ex. piano + chant en même temps).
- **🗣 Voix** : choisissez une piste (piano, basse, chant…) et la **voix du téléphone** annonce en français les notes au moment où elles se jouent. Au piano elle précise la main (« main gauche Do, main droite Mi ») et nomme les accords (« accord La mineur »). Touchez « Voix arrêtée » pour la couper. Il faut une voix française dans Réglages > Synthèse vocale.

## Voix Google, intervalle et grille d'accords (v2.0)
- **Moteur de la voix** : « Voix automatique » (celle du téléphone) ou « Voix Google ». Si la voix Google n'est pas installée, l'app ouvre sa page Play Store (« Synthèse vocale Google ») : un appui sur Installer suffit. Si la voix française manque, l'écran de téléchargement des voix s'ouvre.
- **Intervalle à expliquer** : avancez le curseur du lecteur, touchez **📍 Début**, avancez (20 secondes ou plus), touchez **🏁 Fin**, puis **▶ Expliquer l'intervalle**. La voix dit d'abord le nombre de temps, le tempo et la grille de l'intervalle, puis la musique démarre au point de départ, la voix annonce chaque mesure et chaque note, et tout s'arrête à la fin. En dehors de l'intervalle, la voix se tait.
- **Grille d'accords simple** : l'app trouve le tempo et le nombre de temps par mesure (2, 3 ou 4), puis place **un accord par mesure, à intervalles réguliers**. Seuls six accords sont utilisés : **Do, Ré m, Mi m, Fa, Sol, La m** (aucun accord compliqué). La grille s'affiche dans le Lecteur avec la mesure en cours surlignée.
- « Accords seulement » : la voix ne dit que les mesures et les accords, sans les notes.

## La voix ne parle que sur demande (v2.1)
Sans demande, la lecture est exactement comme avant : la voix ne dit rien et la grille d'accords n'est pas affichée. La voix et la grille n'apparaissent que lorsque vous définissez un intervalle (📍 Début, 🏁 Fin) et touchez **▶ Expliquer l'intervalle**. Les puces de piste dans « Piste à expliquer » servent seulement à choisir la piste commentée (par défaut : le piano, sinon la première piste avec notes).

## Ralenti jusqu'à 10 % (v2.2)
La vitesse va maintenant de **10 % à 150 %** : un curseur « Réglage fin » en plus des puces 0,25× · 0,5× · 0,75× · 1× · 1,25×. Si l'appareil refuse une vitesse très basse, l'app revient à la dernière vitesse acceptée et le dit.

## L'explication comme un cours (v2.3)
Quand vous touchez **▶ Expliquer l'intervalle**, la voix fait un petit cours :
- **Tonalité** : elle la dit (ex. « Fa dièse majeur ») et précise que cette note est notre Do. Tous les accords sont nommés par rapport au Do de la tonalité, avec seulement Do, Ré m, Mi m, Fa, Sol, La m. Un morceau mineur est lu via son relatif majeur.
- **Mesure et tempo** : nombre de temps, battements par minute, un temps = une noire.
- **Grille d'accords avec les durées en valeurs de notes** : « Fa, une ronde, soit 4 temps. Puis Sol, une noire… Ensuite on reprend la grille depuis le début. » Les changements d'accord tombent de préférence sur les temps forts.
- **Durée de validité** : « Cette grille fonctionne pendant 8 mesures, de … à …, elle tourne 2 fois ».
- **Intro et pauses** : l'instrument qui joue en premier fait l'intro ; quand le chant s'arrête, l'instrument qui joue fait la pause (ou la fin). Pour ces passages la voix donne **uniquement les notes**, jamais d'accord. Les notes sont aussi écrites sur la fiche du Lecteur. Réglage « Noms des notes » : vrais noms ou par rapport au Do de la tonalité.
- Pendant la lecture : « Mesure 5, Fa », « puis Sol », « On reprend… ». Le réglage « Accords + notes de la piste » ajoute aussi les notes de la piste choisie dans les parties chantées.
Il faut une piste de chant (nom contenant chant, voix ou vocal) avec ses notes analysées pour détecter l'intro et les pauses.

## Démonstration en tapant les temps (v2.4)
Après l'introduction parlée, la voix montre la grille : un **coup de main par temps**, et l'accord est dit au moment où il change (ex. « Do » puis quatre coups, « Sol » puis quatre coups…). Tour 1 : les accords. Tour 2, « on recommence » : elle relit la grille avec la durée de chaque accord (« Do, une ronde »). Puis la musique démarre. Le rythme de la démonstration suit le tempo du morceau (jamais plus rapide que 110 battements par minute) et le réglage de vitesse.

## Version 3.0 : séparation plus fiable sur tous les téléphones
- **Réseau instable** : l'envoi est réessayé 3 fois et chaque téléchargement de piste 3 fois, au lieu d'échouer au premier incident.
- **Application fermée par Android** (téléphones à batterie agressive) : la tâche MVSEP est mémorisée et la séparation **reprend toute seule** à la réouverture, sans renvoyer le fichier.
- **Écran éteint** : le téléphone reste éveillé pendant la séparation (verrou de veille partiel).
- **Mémoire** : application autorisée à utiliser plus de mémoire, et le décodage audio n'en gaspille plus (moins de plantages sur les téléphones de 2 à 3 Go).
- **Décodage audio** : prise en charge des téléphones qui décodent en flottant, en plus du 16 bits.
- **Place disponible** vérifiée avant de commencer, avec un message clair.
- **Messages d'erreur précis** : pas d'Internet, réseau trop lent, date/heure du téléphone fausse (connexion sécurisée refusée), clé API refusée, mémoire insuffisante, plus de place.
- Les requêtes s'identifient avec un User-Agent standard (certains réseaux bloquent celui par défaut d'Android).

## Clé enregistrée automatiquement (v3.1)
Au premier lancement après l'installation, la clé MVSEP intégrée est enregistrée toute seule (plus besoin de la saisir dans Profil). Elle n'est plus remplacée par la clé en ligne ; si vous en saisissez une autre dans Profil, elle est conservée.
