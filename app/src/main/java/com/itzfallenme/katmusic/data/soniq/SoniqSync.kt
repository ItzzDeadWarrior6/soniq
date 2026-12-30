package com.itzfallenme.katmusic.data.soniq

import android.util.Log
import com.itzfallenme.katmusic.data.generate.GeneratedTrack
import com.itzfallenme.katmusic.data.generate.isLocalFile
import com.itzfallenme.katmusic.data.generate.sameSongAs
import com.itzfallenme.katmusic.data.generate.youtubeVideoIdOrNull
import com.itzfallenme.katmusic.data.local.SettingsPreferences
import com.itzfallenme.katmusic.data.playlist.LikedSongsManager
import com.itzfallenme.katmusic.data.playlist.PlaylistRepository
import com.itzfallenme.katmusic.data.playlist.SavedPlaylist
import com.itzfallenme.katmusic.data.playlist.isYouTubeOnly
import com.itzfallenme.katmusic.data.repository.SongPlayStatsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "SoniqSync"
private const val MAX_TRACKS = 500
private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")

private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    .take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** The id a track is known by on the server. Null for audio files that exist only on this phone. */
private fun GeneratedTrack.syncId(): String? = when {
    isSoniqUrl(url) -> soniqTrackId(url)
    isLocalFile() -> null
    else -> youtubeVideoIdOrNull() ?: "q:" + hash(key)
}

private fun GeneratedTrack.toRemote(): SoniqTrack? =
    syncId()?.let { SoniqTrack(it, name, artist, artworkUrl?.takeIf { art -> art.startsWith("https://") }.orEmpty()) }

private fun SoniqTrack.toLocal() = GeneratedTrack(
    name = title,
    artist = artist,
    artworkUrl = art.ifBlank { null },
    url = when {
        id.startsWith("q:") -> ""
        ':' in id -> soniqUrl(id)
        YOUTUBE_ID.matches(id) -> "https://music.youtube.com/watch?v=$id"
        else -> ""
    },
)

private fun strings(array: JSONArray?): List<String> =
    if (array == null) emptyList() else (0 until array.length()).map { array.getString(it) }

/** What one playlist looked like the last time both sides agreed. */
private data class Link(val localId: Long, val name: String, val ids: List<String>, val version: Int)

/**
 * Two-way sync of favourites, custom playlists and listening history.
 * Each side is compared with the last agreed state, so deletions travel too.
 */
@Singleton
class SoniqSync @Inject constructor(
    private val account: SoniqAccount,
    private val playlistRepository: PlaylistRepository,
    private val likedSongs: LikedSongsManager,
    private val settings: SettingsPreferences,
    private val stats: SongPlayStatsRepository,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()
    private var started = false

    @OptIn(FlowPreview::class)
    fun start() {
        if (started) return
        started = true
        scope.launch {
            launch { playlistRepository.changes.debounce(5_000L).collect { syncQuietly() } }
            while (true) {
                syncQuietly()
                delay(5 * 60_000L)
            }
        }
    }

    private suspend fun syncQuietly() {
        try {
            sync()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Log.w(TAG, "Sync failed; will retry", error)
        }
    }

    suspend fun sync() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!account.signedIn) return@withLock
            val state = JSONObject(account.syncState.ifBlank { "{}" })
            // Each part saves its own progress, so one failure does not undo the others.
            syncFavorites(state)
            account.syncState = state.toString()
            syncPlaylists(state)
            account.syncState = state.toString()
            syncHistory(state)
            account.syncState = state.toString()
        }
    }

    private suspend fun syncFavorites(state: JSONObject) {
        if (!settings.likedSongsLocalSync.first()) return
        val playlist = playlistRepository.getLikedSongs()
        val local = playlist?.tracks.orEmpty().mapNotNull { t -> t.syncId()?.let { it to t } }.toMap()
        val remote = account.favorites().associateBy { it.id }
        // With no local list there is nothing to compare against, so never treat that as "everything deleted".
        val base = if (playlist == null) emptySet() else strings(state.optJSONArray("favorites")).toSet()

        val addHere = remote.keys - local.keys - base
        if (addHere.isNotEmpty() && likedSongs.mergeTracks(addHere.map { remote.getValue(it).toLocal() })) {
            // A server entry for a song already liked here under another id is a duplicate.
            // Drop it, or unliking the song later would bring it back.
            val liked = playlistRepository.getLikedSongs()?.tracks.orEmpty()
            val ids = liked.mapNotNull { it.syncId() }.toSet()
            addHere.filter { it !in ids }.map { remote.getValue(it) }
                .filter { entry -> liked.any { it.sameSongAs(entry.toLocal()) } }
                .forEach { account.setFavorite(it, true) }
        }
        (base intersect local.keys).filter { it !in remote }.forEach { likedSongs.toggle(local.getValue(it)) }
        (local.keys - remote.keys - base).forEach { id -> local.getValue(id).toRemote()?.let { account.setFavorite(it, false) } }
        (base intersect remote.keys).filter { it !in local }.forEach { account.setFavorite(remote.getValue(it), true) }

        val after = playlistRepository.getLikedSongs()?.tracks.orEmpty().mapNotNull { it.syncId() }.toSet()
        val onServer = account.favorites().map { it.id }.toSet()
        state.put("favorites", JSONArray((after intersect onServer).toList()))
    }

    private suspend fun syncPlaylists(state: JSONObject) {
        val locals = playlistRepository.getAll()
            .filter { it.mode == "custom" && !it.isYouTubeOnly }
            .associateBy { it.id }.toMutableMap()
        val remotes = account.playlists().associateBy { it.id }.toMutableMap()
        val saved = state.optJSONObject("playlists") ?: JSONObject()
        val links = saved.keys().asSequence().toList().associateWith { id ->
            val o = saved.getJSONObject(id)
            Link(o.getLong("local"), o.getString("name"), strings(o.getJSONArray("ids")), o.getInt("version"))
        }.toMutableMap()

        fun ids(playlist: SavedPlaylist) = playlist.tracks.mapNotNull { it.syncId() }.distinct()
        fun remember() {
            val out = JSONObject()
            links.forEach { (id, l) ->
                out.put(id, JSONObject().put("local", l.localId).put("name", l.name)
                    .put("ids", JSONArray(l.ids)).put("version", l.version))
            }
            state.put("playlists", out)
            account.syncState = state.toString()
        }
        fun push(serverId: String, playlist: SavedPlaylist, version: Int) {
            val tracks = playlist.tracks.mapNotNull { it.toRemote() }.distinctBy { it.id }
            if (tracks.size > MAX_TRACKS) {
                Log.w(TAG, "\"${playlist.title}\" has more than $MAX_TRACKS songs and was not uploaded")
                return
            }
            try {
                val newVersion = account.putPlaylist(serverId, playlist.title, tracks, version)
                links[serverId] = Link(playlist.id, playlist.title, ids(playlist), newVersion)
            } catch (error: SoniqException) {
                // 409: changed elsewhere, merged on the next run. 410: deleted elsewhere.
                if (error.code == 410) links.remove(serverId) else if (error.code != 409) throw error
            }
        }
        /** Writes server content into a phone playlist, keeping songs that only exist on the phone. */
        suspend fun apply(playlist: SavedPlaylist, name: String, tracks: List<SoniqTrack>): SavedPlaylist {
            val known = playlist.tracks.mapNotNull { t -> t.syncId()?.let { it to t } }.toMap()
            val merged = tracks.map { known[it.id] ?: it.toLocal() } + playlist.tracks.filter { it.syncId() == null }
            if (merged != playlist.tracks) playlistRepository.replaceTracksForSync(playlist.id, merged)
            if (name != playlist.title) playlistRepository.rename(playlist.id, name)
            return playlistRepository.getById(playlist.id) ?: playlist
        }

        // 1. Playlists that were already linked.
        for ((serverId, link) in links.toMap()) {
            val local = locals.remove(link.localId)
            val remote = remotes.remove(serverId)
            if (local == null) {
                links.remove(serverId)
                if (remote != null) {
                    if (remote.version == link.version) account.deletePlaylist(serverId)
                    else remotes[serverId] = remote // edited elsewhere after we deleted it: bring it back
                }
                continue
            }
            val localChanged = local.title != link.name || ids(local) != link.ids
            if (remote == null) {
                links.remove(serverId)
                if (localChanged) push("android-${UUID.randomUUID()}", local, 0)
                else playlistRepository.delete(local.id)
                continue
            }
            val remoteChanged = remote.version != link.version
            if (localChanged && remoteChanged) {
                val mine = local.tracks.mapNotNull { it.toRemote() }
                val updated = apply(local, remote.name, (remote.tracks + mine).distinctBy { it.id })
                push(serverId, updated, remote.version)
            } else if (localChanged) {
                push(serverId, local, link.version)
            } else if (remoteChanged) {
                val updated = apply(local, remote.name, remote.tracks)
                links[serverId] = Link(updated.id, updated.title, ids(updated), remote.version)
            }
        }
        remember()

        // 2. New on the server: join a phone playlist of the same name, or create one.
        for (remote in remotes.values) {
            val match = locals.values.firstOrNull { it.title.equals(remote.name, ignoreCase = true) }
            if (match != null) {
                locals.remove(match.id)
                val mine = match.tracks.mapNotNull { it.toRemote() }
                val updated = apply(match, match.title, (remote.tracks + mine).distinctBy { it.id })
                push(remote.id, updated, remote.version)
            } else {
                val titles = playlistRepository.titles().map { it.lowercase() }.toSet()
                var title = remote.name
                var n = 2
                while (title.lowercase() in titles || title.equals("Liked Songs", ignoreCase = true)) title = "${remote.name} ($n)".also { n++ }
                val created = playlistRepository.createCustom(title)
                val updated = apply(created, created.title, remote.tracks)
                links[remote.id] = Link(updated.id, updated.title, ids(updated), remote.version)
                // A renamed copy is uploaded under its new name on the next run.
                if (updated.title != remote.name) links[remote.id] = links.getValue(remote.id).copy(name = remote.name)
            }
            remember()
        }

        // 3. New on the phone.
        locals.values.forEach { push("android-${UUID.randomUUID()}", it, 0) }
        remember()
    }

    private suspend fun syncHistory(state: JSONObject) {
        val sentUpTo = state.optLong("historyUpTo")
        val pulled = strings(state.optJSONArray("pulled")).toMutableSet()
        val fresh = stats.allStats()
            .filter { it.lastPlayedAtMillis / 1000 > sentUpTo && "${it.trackKey}|${it.lastPlayedAtMillis / 1000}" !in pulled }
            .filter { it.title.isNotBlank() && it.playCount + it.skipCount + it.totalPlayTimeMs > 0 }
            .sortedBy { it.lastPlayedAtMillis }
        if (fresh.isNotEmpty()) {
            account.addHistory(fresh.map {
                val seconds = it.lastPlayedAtMillis / 1000
                val track = SoniqTrack(it.videoId ?: ("q:" + hash(it.trackKey)), it.title, it.artist,
                    it.artworkUrl?.takeIf { art -> art.startsWith("https://") }.orEmpty())
                SoniqAccount.Play(track, seconds, hash("${it.trackKey}|$seconds"))
            })
            state.put("historyUpTo", fresh.last().lastPlayedAtMillis / 1000)
        }
        // Plays made elsewhere show up in the phone's recently played list.
        for (play in account.history().asReversed()) {
            val videoId = play.track.id.takeIf { YOUTUBE_ID.matches(it) }
            stats.mergeRemotePlay(play.track.title, play.track.artist, videoId, play.track.art.ifBlank { null }, play.playedSeconds * 1000)
                ?.let { key -> pulled.add("$key|${play.playedSeconds}") }
        }
        state.put("pulled", JSONArray(pulled.toList().takeLast(500)))
    }
}
