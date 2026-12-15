# Visage RuxFace (option `face_backend`)

Par défaut rien ne change : `face_backend` = `geeuiface`, les visages sont les clips vidéo (GeeUIFace via le bus
Letianpai, et le TextureView de VoiceActivity).

Avec `face_backend` = `ruxface` **et** l'appli RuxFace (`com.ogrums.ruxface`, visage vectoriel OpenGL) installée :

| avant (GeeUIFace) | avec RuxFace |
|---|---|
| `bus.showFace(id)` → `setExpression controlFace` → GeeUIFace décode le clip | l'id est seulement noté (`VoiceHud.face`), GeeUIFace n'est pas sollicité |
| VoiceActivity joue `dialogueFace(mode, playing, pose)` + rémanence de l'émotion | `FaceDirector` (même logique, dans le service) → broadcast `com.ogrums.ruxface.STATE --es face hNNNN` toutes les 100 ms si changement (renvoi toutes les 5 s) |
| bouche du clip h0292 (fixe) | `com.ogrums.ruxface.LEVEL` toutes les 40 ms : enveloppe du clip TTS WAV (`SpeechEnvelope`) → ouverture de la bouche ; mp3/ogg : bouche simulée par RuxFace |
| `ScreenOn.bringToFront()` remet VoiceActivity devant | remet RuxFace devant (`--es renderer gl --ez auto false --es face …`), au plus toutes les 4 s |
| — | `RuxFaceLink.params(json)` : expression composée (`com.ogrums.ruxface.PARAMS`), prête pour la suite |

Mêmes identifiants qu'aujourd'hui : écoute `listen_face` (h0347), attente backend `backend_face` (h0242), parole
h0292, émotions, repos `RestFace` (h0059 ou humeur). RuxFace les traduit avec sa table `FaceTags` (h0242 → son
propre visuel « waiting »).

Repli : si RuxFace n'est pas installé (vérifié toutes les 10 s), tout repasse sur GeeUIFace. Pour revenir en
arrière : `face_backend` = `geeuiface` (menu Réglages, ou extra de lancement si rien n'est enregistré).
VoiceActivity lancée en `--es mode debug` garde ses clips et n'est pas recouverte au démarrage.

## Essai sur le robot (à faire avec accord)

APK : `app-debug.apk` de la branche `feat/ruxface-backend`, signé avec la même clé que la version installée
(`adb install -r` garde les réglages).

```bash
adb install -r app-debug.apk
# choisir RuxFace : menu Réglages de VoiceActivity (bande du bas) → « Visage » = ruxface → Enregistrer
# (ou, si aucune valeur n'est enregistrée : am start -n com.geeui.voice/.VoiceActivity --es face_backend ruxface)
adb logcat -s GeeUIVoiceRux GeeUIVoiceTest RuxFace
```
À vérifier : RuxFace passe devant au démarrage ; « Hi RUX » / « Hey Dobby » → visage d'écoute (anneaux), phrase
envoyée → attente (anneau de chargement), réponse → bouche qui suit la voix, puis l'émotion ~3 s, puis repos ;
journal `ruxface face hNNNN` dans events.log. Retour : `face_backend` = `geeuiface`.

## Animation « photo prise » (option `shutter_fx`, RuxFace v7)

Réglage `shutter_fx` = `off` (défaut : rien n'est envoyé, rien ne change), `video` (son de la vidéo : fermeture à l'armement + déclic à chaque prise)
ou `ia` (claquement IA court). Actif seulement avec `face_backend` = `ruxface` **et** RuxFace installé (`RuxFaceLink.shutterOn`).
Les yeux du visage deviennent une icône d'obturateur cyan sur le fond bleu nuit, flash à chaque prise, puis le visage revient.
**Le son est joué par RuxFace** (moteur `SfxEngine`, une seule piste, volume non modifié) : GeeUIVoice n'ajoute aucun lecteur audio.

| Moment | Message envoyé (`com.ogrums.ruxface.SHUTTER`) | Où |
|---|---|---|
| « Qu'est-ce que tu vois ? » (photo de vision) | `mode=begin countdown=0 shots=1` à l'armement, `mode=shot n=1 of=1` **au moment réel de la capture** (arrivée de l'image retenue de `RobotCamera`), `mode=end` seulement si aucune photo n'a été prise (caméra refusée) | `Loop` (lambda caméra) |
| « Retiens mon visage » (3 empreintes) | `mode=begin countdown=3 shots=3`, première prise 3,45 s plus tard, puis `shot n of=3` à chaque image réellement saisie par la caméra, 0,8 s d'écart (`SHOT_GAP_MS` 300 → 800 **seulement si l'animation est active**), `end` si interrompu avant la dernière prise | `FaceRecognizer.enrollSamples` |

`single` n'est plus utilisé par GeeUIVoice (il ajoute ≈ 0,46 s avant le flash), il reste disponible dans RuxFace. Après la dernière prise
RuxFace ramène lui-même le visage : pas de `end` (il écraserait le maintien de sortie).

**Mute micro (`sfxUntil`)** : `RuxFaceLink.sfx` (`SfxMute`) avance `sfxUntil` à chaque `begin` et chaque `shot`, la boucle d'écoute (`allowBargeIn`) ignore le micro tant que `now < sfxUntil`.
Constantes mesurées sur le robot (`ShutterTiming`, latence de sortie 80 ms comprise) :

| Son | à l'armement | par prise |
|---|---|---|
| vidéo | `MIC_MUTE_VIDEO_ARM_MS` = 355 ms | `MIC_MUTE_VIDEO_SHOT_MS` = 442 ms |
| IA | 0 (pas de son) | `MIC_MUTE_MS` = 230 ms |

Essai : `adb shell am start -n com.geeui.voice/.VoiceActivity --es face_backend ruxface --es shutter_fx video` (enregistré dans les réglages ; retour : `shutter_fx` = `off`).
Rien n'est installé ni testé sur le robot dans cette PR.
