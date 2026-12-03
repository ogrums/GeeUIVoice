/** État partagé de l'écran : mode (écoute, attente, parole), textes, visage, et si le micro est ouvert. */
package com.geeui.voice

/** Informations partagées avec l'écran. Elles sont écrites depuis le fil du micro et lues depuis l'écran. */
object VoiceHud {
    @Volatile var level: Float = 0f
    @Volatile var mode: String = "idle"
    @Volatile var line: String = ""
    @Volatile var heard: String = ""
    @Volatile var answer: String = ""
    @Volatile var diag: String = ""
    @Volatile var playing: Boolean = false
    /** Mic stays closed until this clock time, so the speaker tail is not transcribed. */
    @Volatile var hearAfter: Long = 0L
    @Volatile var mic: Boolean = false
    /** True while VoiceService has a loop (even if AudioRecord is not open yet). */
    @Volatile var running: Boolean = false
    /** Face id to play, h0006 and the others. Empty until a pose starts. */
    @Volatile var face: String = ""
    /** True between VoiceActivity onStart and onStop: our face is on screen. */
    @Volatile var visible: Boolean = false
    /** True while VoiceActivity runs as the debug / button screen (RuxFace is then not put on top at start). */
    @Volatile var debugScreen: Boolean = false
    /** Rest clip playback: replay every 30 s (default), loop, or once. The gap drifts (no burn-in). */
    @Volatile var idleVideo: com.geeui.voice.bus.IdleVideo = com.geeui.voice.bus.IdleVideo.DEFAULT

    /** Every showFace of the current turn, with timestamps. Cleared at the start of a turn. */
    val faceEvents = java.util.concurrent.CopyOnWriteArrayList<com.geeui.voice.session.FaceEvent>()

    /** Note qu'un visage vient d'être demandé, pour le compte rendu d'un test. */
    fun recordFace(id: String, atMs: Long = System.currentTimeMillis()) {
        face = id
        faceEvents += com.geeui.voice.session.FaceEvent(id, atMs)
    }

    /** Efface l'historique des visages, au début d'un nouveau tour. */
    fun clearFaceEvents() {
        faceEvents.clear()
    }

    /** Visage montré pendant que le robot parlait, d'après l'historique. */
    fun faceDuringSpeech(): String = com.geeui.voice.session.faceDuringSpeech(faceEvents)
}
