package com.itzfallenme.katmusic.shared.provider

/** Mirrors the JSON of the SONIQ backend. Matching happens only on the server (POST /v1/match). */
data class Quality(val codec: String, val bitDepth: Int?, val sampleRate: Int?, val tier: String?, val verified: Boolean)

data class Recording(val title: String, val artist: String, val album: String?, val isrc: String?, val durationSeconds: Double?)

data class SoniqTrack(val id: String, val provider: String, val recording: Recording, val quality: Quality?, val playPath: String)

enum class PlaybackState { LOADING, PLAYING, PAUSED, SOURCE_UNAVAILABLE, ERROR }
