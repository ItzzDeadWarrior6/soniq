package com.itzfallenme.katmusic.data.soniq

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

const val SONIQ_SERVER = "https://soniq.vampiremart.store"
private const val TRACK_PREFIX = "soniq://track/"

/** A playback address for a song stored on the SONIQ server. It is turned into a real link each time it is opened. */
fun soniqUrl(id: String) = TRACK_PREFIX + id
fun isSoniqUrl(url: String?) = url?.startsWith(TRACK_PREFIX) == true
fun soniqTrackId(url: String) = url.removePrefix(TRACK_PREFIX)

data class SoniqTrack(val id: String, val title: String, val artist: String, val art: String = "") {
    fun json(): JSONObject = JSONObject().put("id", id).put("title", title).put("artist", artist).put("art", art)

    companion object {
        fun of(o: JSONObject) = SoniqTrack(o.getString("id"), o.optString("title"), o.optString("artist"), o.optString("art"))
    }
}

class SoniqException(val code: Int, message: String) : IOException(message)

enum class SyncResult { UPDATED, OFFLINE, SIGNED_OUT }

/** What the "Licence activated" screen shows. Unknown values are null and their rows are hidden. */
data class ActivationInfo(val until: Long, val days: Int?, val devices: Int?, val deviceLimit: Int?)

sealed interface ActivationResult {
    data class Activated(val info: ActivationInfo) : ActivationResult
    /** [block] is REVOKED or EXPIRED for the user's own old key, null for a wrong or used one. */
    data class Rejected(val block: Block?, val endedAt: Long) : ActivationResult
    data object Offline : ActivationResult
    data class Failed(val message: String) : ActivationResult
}

/** SONIQ account session, licence state and the server API. */
@Singleton
class SoniqAccount @Inject constructor(
    @ApplicationContext context: Context,
    private val http: OkHttpClient,
) {
    private data class Tokens(val access: String, val refresh: String)
    private data class Reply(val code: Int, val body: String, val time: Long)

    private val prefs = context.getSharedPreferences("soniq", Context.MODE_PRIVATE)
    private val refreshLock = Any()
    private val syncLock = Mutex()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var lastAttempt = 0L

    /** A session from a launch where "Remember me" was off. It is only used to sign it out. */
    private var forgotten: Tokens? = null

    @Volatile private var session: Tokens? = null

    val recordState = MutableStateFlow<LicenceRecord?>(null)

    var record: LicenceRecord?
        get() = recordState.value
        private set(value) { recordState.value = value }

    val signedInState = MutableStateFlow(false)
    val server: String get() = prefs.getString("server", null) ?: SONIQ_SERVER
    val signedIn: Boolean get() = session != null
    val email: String get() = prefs.getString("email", null).orEmpty()

    /** Sync bookkeeping lives beside the session, so signing out forgets both. */
    var syncState: String
        get() = prefs.getString("sync", "").orEmpty()
        set(value) { prefs.edit().putString("sync", value).apply() }

    private val remember: Boolean get() = prefs.getBoolean("remember", true)

    init {
        load()
    }

    private fun wall() = System.currentTimeMillis() / 1000

    private fun load() {
        // Earlier versions kept the tokens in plain text. Move them into the Keystore once.
        val plainAccess = prefs.getString("access", null)
        val plainRefresh = prefs.getString("refresh", null)
        if (plainAccess != null && plainRefresh != null) {
            saveTokens(Tokens(plainAccess, plainRefresh))
        }
        val stored = SecureStore.open(prefs.getString("tokens", null))?.let { text ->
            runCatching { JSONObject(text).let { Tokens(it.getString("access"), it.getString("refresh")) } }.getOrNull()
        }
        if (stored != null && !remember) {
            forgotten = stored
            prefs.edit().remove("tokens").remove("licence").commit()
            return
        }
        session = stored
        record = SecureStore.open(prefs.getString("licence", null))?.let { text ->
            runCatching {
                val o = JSONObject(text)
                LicenceRecord(
                    o.getLong("until"), o.getLong("verified"), o.getLong("seen"),
                    o.optString("block").takeIf { it.isNotEmpty() }?.let(Block::valueOf), o.optString("key"),
                )
            }.getOrNull()
        }
        signedInState.value = session != null
    }

    /** Written synchronously: the server rotates refresh tokens, so losing the new one signs the user out. */
    private fun saveTokens(tokens: Tokens) {
        session = tokens
        val sealed = SecureStore.seal(
            JSONObject().put("access", tokens.access).put("refresh", tokens.refresh).toString(),
        )
        prefs.edit().remove("access").remove("refresh").apply {
            if (sealed != null) putString("tokens", sealed) else remove("tokens")
        }.commit()
        signedInState.value = true
    }

    private fun saveRecord(value: LicenceRecord) {
        record = value
        val json = JSONObject().put("until", value.until).put("verified", value.verifiedAt)
            .put("seen", value.seenAt).put("block", value.block?.name.orEmpty()).put("key", value.key)
        SecureStore.seal(json.toString())?.let { prefs.edit().putString("licence", it).apply() }
    }

    private fun clearSession() {
        session = null
        record = null
        prefs.edit().clear().commit()
        signedInState.value = false
    }

    private fun send(url: String, body: JSONObject?, token: String?): Reply {
        val request = Request.Builder().url(url).apply {
            body?.let { post(it.toString().toRequestBody("application/json".toMediaType())) }
            token?.let { header("Authorization", "Bearer $it") }
        }.build()
        return http.newCall(request).execute().use {
            Reply(it.code, it.body?.string().orEmpty(), it.headers.getDate("Date")?.time?.div(1000) ?: wall())
        }
    }

    private fun check(reply: Reply): String {
        if (reply.code == 200) return reply.body
        val error = runCatching { JSONObject(reply.body).optString("error") }.getOrNull()
        throw SoniqException(reply.code, error?.takeIf { it.isNotBlank() } ?: "SONIQ server error ${reply.code}")
    }

    private fun parseTokens(text: String) =
        JSONObject(text).let { Tokens(it.getString("access"), it.getString("refresh")) }

    /** The server rotates refresh tokens, so only one caller may refresh at a time. */
    private fun refresh(staleAccess: String) = synchronized(refreshLock) {
        val current = session ?: throw SoniqException(401, "Sign in to SONIQ")
        if (current.access != staleAccess) return@synchronized
        val reply = send("$server/v1/refresh", JSONObject().put("refresh", current.refresh), null)
        if (reply.code == 401) {
            // The server has ended this session (signed out, banned or pushed off by the device limit).
            clearSession()
            Licence.lock(Block.NEEDS_KEY, letFinish = true)
        }
        saveTokens(parseTokens(check(reply)))
    }

    /** Blocking. Signed-in request that renews the session once if needed. */
    private fun authedReply(path: String, body: JSONObject? = null): Reply {
        val access = session?.access ?: throw SoniqException(401, "Sign in to SONIQ")
        var reply = send(server + path, body, access)
        if (reply.code == 401) {
            refresh(access)
            reply = send(server + path, body, session?.access)
        }
        // "Activation required": the server's view changed, so fetch it now.
        if (reply.code == 403) background.launch { sync() }
        check(reply)
        return reply
    }

    private fun authed(path: String, body: JSONObject? = null): String = authedReply(path, body).body

    private fun keys(): List<ServerKey> {
        val array = JSONArray(authed("/v1/keys"))
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            ServerKey(o.getString("key"), o.optInt("used") == 1, o.optLong("expires"), !o.isNull("revoked"), o.optInt("days"))
        }
    }

    /** Called once at process start: unlocks from the stored answer, with no network. */
    fun restore() {
        forgotten?.let { old ->
            forgotten = null
            background.launch {
                runCatching { send("$server/v1/logout", JSONObject(), old.access) }.getOrNull()
                    ?.takeIf { it.code == 401 }
                    ?.let {
                        runCatching {
                            val fresh = parseTokens(check(send("$server/v1/refresh", JSONObject().put("refresh", old.refresh), null)))
                            send("$server/v1/logout", JSONObject(), fresh.access)
                        }
                    }
            }
        }
        if (signedIn && server == SONIQ_SERVER && LicencePolicy.localBlock(record, wall()) == null) Licence.unlock()
    }

    fun isStale() = LicencePolicy.isStale(record, wall())

    /** Main thread, on song start or change. Expiry is checked locally; the server is asked at most hourly. */
    fun onPlaybackBoundary() {
        val current = record ?: return
        if (!Licence.active.value) return
        val wall = wall()
        LicencePolicy.localBlock(current, wall)?.let { Licence.lock(it, letFinish = false) }
        if (wall - current.seenAt >= 600) saveRecord(current.copy(seenAt = wall))
        if (LicencePolicy.isStale(current, wall) && wall - lastAttempt >= 300) background.launch { sync() }
    }

    /**
     * Asks the server for the licence state. Only a definite answer changes anything: timeouts,
     * server errors and captive portals leave playback exactly as it was.
     */
    suspend fun sync(): SyncResult = withContext(Dispatchers.IO) {
        syncLock.withLock {
            lastAttempt = wall()
            if (session == null || server != SONIQ_SERVER) return@withLock SyncResult.SIGNED_OUT
            try {
                val reply = authedReply("/v1/me")
                val me = JSONObject(reply.body)
                val until = me.getLong("premiumUntil")
                val previous = record
                val key = previous?.key.orEmpty()
                me.optString("email").takeIf { it.isNotEmpty() }?.let { prefs.edit().putString("email", it).apply() }
                if (me.getBoolean("premium")) {
                    saveRecord(LicenceRecord(until, reply.time, reply.time, null, key))
                    Licence.unlock()
                } else {
                    val keys = runCatching { keys() }.getOrNull()
                    val block = LicencePolicy.denial(previous, until, reply.time, keys)
                    // Keep the old end date for a revoked licence, so later checks still read it as revoked.
                    val end = if (until > 0) until else previous?.until ?: 0L
                    saveRecord(LicenceRecord(end, reply.time, reply.time, block, key))
                    Licence.lock(block, letFinish = true)
                }
                SyncResult.UPDATED
            } catch (error: SoniqException) {
                if (error.code != 401) return@withLock SyncResult.OFFLINE
                clearSession()
                Licence.lock(Block.NEEDS_KEY, letFinish = true)
                SyncResult.SIGNED_OUT
            } catch (error: IOException) {
                SyncResult.OFFLINE
            } catch (error: JSONException) {
                SyncResult.OFFLINE
            }
        }
    }

    suspend fun activate(typed: String): ActivationResult = withContext(Dispatchers.IO) {
        val key = typed.trim().uppercase()
        try {
            try {
                authed("/v1/activate", JSONObject().put("key", key))
            } catch (error: SoniqException) {
                if (error.code == 409) {
                    sync()
                    return@withContext ActivationResult.Failed(error.message.orEmpty())
                }
                if (error.code != 400) throw error
                val mine = runCatching { keys() }.getOrNull()
                val now = wall()
                // An earlier attempt may have worked with its reply lost on the way back.
                val alreadyOurs = mine?.any { it.key == key && it.used && !it.revoked && it.expires > now } == true
                if (!alreadyOurs) {
                    val block = LicencePolicy.rejectedKey(key, mine, now)
                    val ended = mine?.firstOrNull { it.key == key }?.expires ?: 0L
                    return@withContext ActivationResult.Rejected(block, ended)
                }
            }
            val old = record
            saveRecord(old?.copy(key = key, block = null) ?: LicenceRecord(0, 0, wall(), null, key))
            if (sync() != SyncResult.UPDATED) return@withContext ActivationResult.Offline
            if (!Licence.active.value) return@withContext ActivationResult.Failed("This licence is not active")
            ActivationResult.Activated(activationInfo(key))
        } catch (error: SoniqException) {
            ActivationResult.Failed(error.message.orEmpty())
        } catch (error: IOException) {
            ActivationResult.Offline
        } catch (error: JSONException) {
            ActivationResult.Offline
        }
    }

    private fun activationInfo(key: String) = ActivationInfo(
        until = record?.until ?: 0L,
        days = runCatching { keys().firstOrNull { it.key == key }?.days }.getOrNull(),
        devices = runCatching { JSONArray(authed("/v1/devices")).length() }.getOrNull(),
        deviceLimit = runCatching { JSONObject(check(send("$server/v1/public", null, null))).getInt("deviceLimit") }.getOrNull(),
    )

    suspend fun signIn(
        serverUrl: String,
        email: String,
        password: String,
        register: Boolean,
        rememberMe: Boolean = true,
    ) = withContext(Dispatchers.IO) {
        val base = serverUrl.trim().trimEnd('/')
        require(base.startsWith("https://")) { "Server address must start with https://" }
        val path = if (register) "register" else "login"
        val body = JSONObject().put("email", email.trim()).put("password", password).put("device", "android " + android.os.Build.MODEL)
        val tokens = parseTokens(check(send("$base/v1/$path", body, null)))
        clearSession()
        prefs.edit().putString("server", base).putString("email", email.trim().lowercase())
            .putBoolean("remember", rememberMe).commit()
        saveTokens(tokens)
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        runCatching { authed("/v1/logout", JSONObject()) }
        clearSession()
        Licence.lock(Block.NEEDS_KEY, letFinish = false)
    }

    private fun tracks(array: JSONArray) = (0 until array.length()).map { SoniqTrack.of(array.getJSONObject(it)) }

    suspend fun search(query: String): List<SoniqTrack> = withContext(Dispatchers.IO) {
        tracks(JSONObject(authed("/v1/search?q=" + URLEncoder.encode(query, "UTF-8"))).getJSONArray("tracks"))
    }

    /** Blocking: the player calls this on its loader thread. */
    fun streamUrl(id: String): String {
        val url = JSONObject(authed("/v1/stream?id=" + URLEncoder.encode(id, "UTF-8"))).getString("url")
        return if (url.startsWith("/")) server + url else url
    }

    data class Plan(val id: Int, val name: String, val rupees: Double, val days: Int)
    data class Premium(val until: Long, val active: Boolean, val plans: List<Plan>, val gateways: List<String>)

    suspend fun premium(): Premium = withContext(Dispatchers.IO) {
        val me = JSONObject(authed("/v1/me"))
        val plans = JSONArray(authed("/v1/plans"))
        val gateways = JSONArray(authed("/v1/pay-options"))
        Premium(me.getLong("premiumUntil"), me.getBoolean("premium"),
            (0 until plans.length()).map { plans.getJSONObject(it).let { p ->
                Plan(p.getInt("id"), p.getString("name"), p.getInt("paise") / 100.0, p.getInt("days")) } },
            (0 until gateways.length()).map { gateways.getString(it) })
    }

    /** Returns the order id and the checkout page. The server decides the price. */
    suspend fun checkout(plan: Int, gateway: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val o = JSONObject(authed("/v1/checkout", JSONObject().put("plan", plan).put("gateway", gateway)))
        o.getString("order") to o.getString("url")
    }

    suspend fun orderStatus(id: String): String = withContext(Dispatchers.IO) {
        JSONObject(authed("/v1/order?id=" + URLEncoder.encode(id, "UTF-8"))).getString("status")
    }

    // The calls below are blocking and are used by SoniqSync on an IO thread.
    fun favorites(): List<SoniqTrack> = tracks(JSONArray(authed("/v1/favorites")))

    fun setFavorite(track: SoniqTrack, remove: Boolean) {
        authed("/v1/favorites", JSONObject().put("track", track.json()).put("remove", remove))
    }

    data class RemotePlaylist(val id: String, val name: String, val tracks: List<SoniqTrack>, val version: Int)

    fun playlists(): List<RemotePlaylist> {
        val array = JSONArray(authed("/v1/playlists"))
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            RemotePlaylist(o.getString("id"), o.getString("name"), tracks(o.getJSONArray("tracks")), o.getInt("version"))
        }
    }

    /** Returns the new version. A 409 means another device changed it first. */
    fun putPlaylist(id: String, name: String, tracks: List<SoniqTrack>, version: Int): Int {
        val body = JSONObject().put("id", id).put("name", name).put("version", version)
            .put("tracks", JSONArray(tracks.map { it.json() }))
        return JSONObject(authed("/v1/playlists", body)).getInt("version")
    }

    fun deletePlaylist(id: String) {
        authed("/v1/playlists/delete", JSONObject().put("id", id))
    }

    data class Play(val track: SoniqTrack, val playedSeconds: Long, val eventId: String = "")

    fun history(): List<Play> {
        val array = JSONArray(authed("/v1/history"))
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            Play(SoniqTrack.of(o), o.getLong("played"))
        }
    }

    fun addHistory(plays: List<Play>) {
        plays.chunked(100).forEach { chunk ->
            val events = chunk.map {
                JSONObject().put("eventId", it.eventId).put("played", it.playedSeconds).put("track", it.track.json())
            }
            authed("/v1/history", JSONObject().put("events", JSONArray(events)))
        }
    }
}
