# Reconnaissance des visages sur le robot (PR-A)

Décisions prises avec John le 10 décembre 2026 :

- la caméra ne regarde **qu'au mot de réveil** (pas de flux continu) ;
- le module est **dans GeeUIVoice** (paquet `face`), pas dans une appli à part ;
- RUX **salue de lui-même** une personne reconnue ;
- les empreintes restent **sur le robot**, rien ne part dans le cloud, aucune image n'est gardée ni montrée ;
- SFace d'abord, MobileFaceNet possible plus tard (usage privé).

## La chaîne

| Étape | Modèle | Où | Temps mesuré sur le robot (8 déc.) |
|---|---|---|---|
| Photo | Camera2 (`RobotCamera`, 640 px de large, 4 images de mise au point) | caméra avant | ~0,3 à 0,5 s (estimé) |
| Détection | YuNet 2023mar, entrée fixée à 320×320, int8 | NPU | 15 ms + 12 ms de conversion des sorties |
| Alignement | 5 points → gabarit 112×112 (`FaceAlign`) | CPU | < 1 ms |
| Empreinte | SFace 2021dec int8 (128 nombres) | NPU | 7 ms |
| Comparaison | cosinus, meilleur échantillon par personne (`FaceStore`) | CPU | < 1 ms |

- Modèles convertis avec rknn-toolkit2 **1.4.0** (format RKNN 2), dans `app/src/main/assets/face/`. YuNet : licence MIT ; SFace : Apache 2.0 (OpenCV Zoo).
- Runtime NPU : `librknnrt.so` **1.4.0** de rknpu2 (BSD-3, `app/src/main/cpp/LICENSE-rknpu2.txt`), embarqué dans `jniLibs`. Il est ouvert par son chemin dans le dossier lib de l'APK (`useLegacyPackaging = true`), et le modèle est refusé si le runtime ne répond pas 1.4.x. Le runtime du système (`/vendor/lib64/librknnrt.so`, 1.3.0) n'est **jamais** chargé : il a planté le robot pendant le banc sur des détecteurs int8.
- Pilote du robot : RKNPU 0.7.2. Rien à mettre à jour.
- Cohérence vérifiée sur le robot : boîte YuNet à ~1 px de l'ONNX, empreintes SFace int8 à 0,994 de cosinus moyen de l'ONNX, séparation même personne / personnes différentes conservée.

## Seuil

`face_threshold`, vide = **0.40**. Sur LFW avec SFace int8 (simulateur 1.4.0), un taux de fausse acceptation de 1/1000 correspond à 0.36 ; 0.40 est un peu plus strict, pour qu'un inconnu ne soit pas salué sous un autre nom. À ajuster après les premiers essais au salon (éclairage, distance).

## Le salut

`FaceGreeter` : la reconnaissance tourne en fond pendant que la personne parle. Le salut ne coupe pas la question : `VoiceSession` le dit juste avant de traiter le tour (« Bonjour John ! », « Bonsoir » après 18 h), une seule fois par personne toutes les 30 minutes, et seulement si la reconnaissance date de moins de 30 s.

## Enregistrer quelqu'un (pour les premiers essais)

Le dialogue à la voix (« retiens mon visage ») viendra dans une PR suivante. En attendant, avec l'APK debug et `face_recog=on`, la personne devant le robot :

```text
adb shell am broadcast -a com.geeui.voice.FACE_ENROLL -n com.geeui.voice/.FaceAdminReceiver --es name John
adb shell am broadcast -a com.geeui.voice.FACE_LOOK   -n com.geeui.voice/.FaceAdminReceiver
adb shell am broadcast -a com.geeui.voice.FACE_LIST   -n com.geeui.voice/.FaceAdminReceiver
adb shell am broadcast -a com.geeui.voice.FACE_FORGET -n com.geeui.voice/.FaceAdminReceiver --es name John
```

Résultat dans logcat (tag `GeeUIVoiceTest`) et dans le journal d'événements. Les empreintes sont dans `files/face/gallery.tsv` (une ligne par échantillon : nom, tabulation, 128 floats en base64), jamais d'image.

## Ce qui reste

- Test sur le robot (installation de l'APK, enregistrement, reconnaissance au réveil, mesure du temps photo + NPU).
- Enregistrement à la voix et « oublie mon visage ».
- Donner le prénom reconnu au sidecar (session par personne, comme la voix).
- Réglage du seuil après essais ; MobileFaceNet si SFace ne suffit pas.
