# Centralisation des appels réseau sur le sidecar (niveau B)

Depuis cette évolution, l'application robot `GeeUIVoice` n'a plus qu'une seule adresse serveur : `sidecar` (par défaut `http://nimbus:13306`).

## Routage des appels

- **Chat** : `<sidecar>/v1/chat/completions` (flux SSE)
- **Liste des modèles** : `<sidecar>/v1/models`
- **Transcription (STT)** : `<sidecar>/v1/audio/transcriptions` — aucun repli direct vers Lemonade (`:13305`)
- **Voix (TTS)** : `<sidecar>/v1/audio/speech` — lecture en flux PCM par défaut (`tts_stream=on`) avec repli MP3 automatique via le sidecar. Les appels directs Kokoro (`:13305`) et Phonon (`:8880`) sont retirés.
- **Hermes** : `<sidecar>/hermes/…`
- **Initiative** : `<sidecar>/v1/robot/pending` et `/v1/robot/ack`
- **Santé** : `GET <sidecar>/health`

Restent strictement locaux sur le robot : RuxFace, AIDL, caméra, galerie de visages, mot de réveil (et téléchargement ponctuel du modèle Vosk).

## Contrat `GET /health` et CosyVoice

Le sidecar répond `200` sur `GET /health` avec un JSON sans secret contenant `"cosyvoice_enabled": true|false`.
L'application ne sélectionne CosyVoice (`TtsEngine.COSYVOICE`) que si `GET /health` répond `2xx` **et** `cosyvoice_enabled` vaut `true`. Quand CosyVoice est coupé, les phrases émotionnelles restent sur le chemin normal du sidecar (flux PCM Pocket TTS, repli MP3).

## Anciens réglages (`lemonade`, `phonon`, `phonon_voice`)

Les anciens réglages éventuellement présents dans les préférences ou les extras de lancement restent lisibles via `VoiceSettings.readLegacy` (sans erreur et sans effacer les préférences), mais ne déclenchent plus aucun appel direct.

## Retour arrière

1. **Sans réinstaller tout de suite** : tous les réglages d'inférence (modèles, nanobot, moteur/voix/format TTS) se pilotent sur la page `http://nimbus:13306/robot/config`.
2. **Revenir à l'APK précédent** : réinstaller l'APK précédent signé avec la même clé par `adb install -r <ancien.apk>`. Les anciennes préférences `lemonade` et `phonon` n'ont pas été effacées. **Ne jamais exécuter `adb uninstall` en cas d'erreur de signature.**
3. **Compatibilité temporaire côté sidecar avec un ancien APK** : si le nouveau sidecar est déployé avant le nouvel APK, définir `SIDECAR_HEALTH_ENABLED=0` dans la configuration du sidecar jusqu'à la mise à jour de l'APK.
