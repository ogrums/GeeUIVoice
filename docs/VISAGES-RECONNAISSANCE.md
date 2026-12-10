# Reconnaissance des visages sur le robot

Décisions prises avec John le 10 décembre 2026 :

- la caméra ne regarde **qu'au mot de réveil** (pas de flux continu) ;
- le module est **dans GeeUIVoice** (paquet `face`), pas dans une appli à part ;
- RUX **salue de lui-même** une personne reconnue ;
- les empreintes restent **sur le robot**, rien ne part dans le cloud, aucune image n'est gardée ni montrée ;
- SFace d'abord, MobileFaceNet possible plus tard (usage privé).

## La chaîne

| Étape | Modèle | Où | Temps |
|---|---|---|---|
| Image | Camera2 (`FaceCamera`) : YUV 640×480, gabarit aperçu, image gardée dès que l'exposition est stable | caméra avant | à mesurer (voir « Temps ») |
| Conversion | YUV → bitmap (`Yuv`, en mémoire) | CPU | ~20 ms estimés |
| Détection | YuNet 2023mar, entrée fixée à 320×320, int8 | NPU | 15 ms + 12 ms de conversion des sorties (banc du 8 déc.) |
| Alignement | 5 points → gabarit 112×112 (`FaceAlign`) | CPU | < 1 ms |
| Empreinte | SFace 2021dec int8 (128 nombres) | NPU | 7 ms (banc du 8 déc.) |
| Comparaison | cosinus, meilleur échantillon par personne (`FaceStore`) | CPU | < 1 ms |

Premier essai sur le robot (10 déc., PR #47 première version, JPEG + 4 images d'attente, caméra fermée à chaque fois) : 2,2 à 2,7 s par regard, John reconnu à 0,89.

### Temps

Chaque regard écrit sa décomposition dans logcat (tag `GeeUIVoiceTest`) et dans le journal d'événements :

```text
temps visage : ouverture 310 ms, session 120 ms, 1re image 90 ms, image gardée 160 ms (3 images), conversion 18 ms, détection 30 ms, empreinte 9 ms, total 650 ms
```

Ce qui a été fait pour réduire le temps :

- YUV 640×480 au lieu d'un JPEG (plus d'encodage dans la caméra ni de décodage dans l'app) ;
- gabarit aperçu au lieu de photo, image gardée dès que l'exposition automatique a convergé (au moins 2 images après l'ouverture, au plus 10) ;
- la caméra reste ouverte **4 s** après le dernier regard (les 3 photos de l'enregistrement, un deuxième réveil rapproché), puis se ferme ; la fermeture se fait en fond et ne retarde plus le résultat (elle prenait jusqu'à 0,7 s) ;
- les modèles sont chargés sur le NPU au démarrage de l'app, pas au premier réveil.

La caméra ne s'ouvre qu'au réveil (ou pour une phrase visage) ; en dehors de ces quelques secondes elle est fermée. Une photo « qu'est-ce que tu vois ? » ferme d'abord la session visage.

- Modèles convertis avec rknn-toolkit2 **1.4.0** (format RKNN 2), dans `app/src/main/assets/face/`. YuNet : licence MIT ; SFace : Apache 2.0 (OpenCV Zoo).
- Runtime NPU : `librknnrt.so` **1.4.0** de rknpu2 (BSD-3, `app/src/main/cpp/LICENSE-rknpu2.txt`), embarqué dans `jniLibs`. Il est ouvert par son chemin dans le dossier lib de l'APK (`useLegacyPackaging = true`), et le modèle est refusé si le runtime ne répond pas 1.4.x. Le runtime du système (`/vendor/lib64/librknnrt.so`, 1.3.0) n'est **jamais** chargé : il a planté le robot pendant le banc sur des détecteurs int8.
- Pilote du robot : RKNPU 0.7.2. Rien à mettre à jour.
- Cohérence vérifiée sur le robot : boîte YuNet à ~1 px de l'ONNX, empreintes SFace int8 à 0,994 de cosinus moyen de l'ONNX, séparation même personne / personnes différentes conservée.

## Seuil

`face_threshold`, vide = **0.40**. Sur LFW avec SFace int8 (simulateur 1.4.0), un taux de fausse acceptation de 1/1000 correspond à 0.36 ; 0.40 est un peu plus strict, pour qu'un inconnu ne soit pas salué sous un autre nom. À ajuster après les premiers essais au salon (éclairage, distance).

## Le salut

`FaceGreeter` : la reconnaissance tourne en fond pendant que la personne parle. Le salut ne coupe pas la question : `VoiceSession` le dit juste avant de traiter le tour (« Bonjour John ! », « Bonsoir » après 18 h), une seule fois par personne toutes les 30 minutes, et seulement si la reconnaissance date de moins de 30 s.

## Enregistrer, oublier, à la voix

Après « Hi RUX » ou « Hey Dobby » :

- « **Retiens mon visage** » (ou « mémorise ma tête », « souviens-toi de mon visage ») : le prénom vient de la phrase (« retiens mon visage, je m'appelle Léa »), sinon du visage déjà reconnu à ce réveil, sinon de la voix reconnue par le sidecar, sinon RUX demande « Comment tu t'appelles ? » et attend la réponse 20 s. Puis « Regarde-moi sans bouger, John. », 3 photos, « C'est noté, John. Je te reconnaîtrai. ».
- « **Oublie mon visage** » : RUX regarde, et n'oublie que la personne **devant la caméra** (la voix seule ne suffit pas, pour qu'on ne puisse pas effacer quelqu'un d'autre).
- « **Tu me reconnais ?** » / « qui suis-je ? » : « Oui, tu es John. » ou propose de retenir le visage.

Ces phrases ne passent pas par le LLM et ne sortent pas du robot.

## Réglages et démarrage

- `face_recog` (`off`/`on`) et `face_threshold` : menu de l'app, ou extras au lancement. Un extra au lancement est **enregistré** dans les réglages : l'option reste après un redémarrage de l'app ou du robot.
- **Android 11** n'autorise la caméra et le micro d'un service au premier plan que s'il a été (re)lancé pendant que l'app était visible. Lancer donc par l'écran :

```text
adb shell am start -n com.geeui.voice/.VoiceActivity -e face_recog on
```

  `am start-foreground-service` seul (app en arrière-plan) démarre le service mais la caméra est refusée. Le service déclare maintenant les types `microphone|camera`, et l'écran GeeUIVoice, à chaque retour au premier plan, relance le service (`FGS_REFRESH`) pour qu'Android lui rende ces droits. Si la caméra reste bloquée, le journal le dit : « caméra bloquée par Android ; … ouvrir l'écran GeeUIVoice une fois ».

## Commandes adb (APK debug, essais)

```text
adb shell am broadcast -a com.geeui.voice.FACE_ENROLL -n com.geeui.voice/.FaceAdminReceiver --es name John
adb shell am broadcast -a com.geeui.voice.FACE_LOOK   -n com.geeui.voice/.FaceAdminReceiver
adb shell am broadcast -a com.geeui.voice.FACE_LIST   -n com.geeui.voice/.FaceAdminReceiver
adb shell am broadcast -a com.geeui.voice.FACE_FORGET -n com.geeui.voice/.FaceAdminReceiver --es name John
```

Résultat dans logcat (tag `GeeUIVoiceTest`, avec le détail des temps pour FACE_LOOK) et dans le journal d'événements. Les empreintes sont dans `files/face/gallery.tsv` (une ligne par échantillon : nom, tabulation, 128 floats en base64), jamais d'image.

## Ce qui reste

- Mesurer sur le robot les nouveaux temps (froid et caméra encore ouverte) et l'enregistrement à la voix.
- Donner le prénom reconnu au sidecar / nanobot (il faut un champ côté GeeUIVoiceSidecar ; pas fait).
- Réglage du seuil après plus d'essais ; MobileFaceNet si SFace ne suffit pas.
