package com.itzfallenme.katmusic.data.soniq

/** Licence rules with no Android types, so they can be tested on a plain JVM. Times are epoch seconds. */

const val LIFETIME_UNTIL = 4_102_444_800L

/** Why playback is not allowed. */
enum class Block { NEEDS_KEY, EXPIRED, REVOKED, RECHECK }

/** The last answer the server gave about this account, as kept (encrypted) on the phone. */
data class LicenceRecord(
    val until: Long,
    val verifiedAt: Long,
    /** Latest clock reading seen since [verifiedAt]; winding the clock back cannot go behind it. */
    val seenAt: Long,
    val block: Block?,
    /** The key that was activated on this phone, when it was activated here. */
    val key: String,
)

/** One row of GET /v1/keys. */
data class ServerKey(val key: String, val used: Boolean, val expires: Long, val revoked: Boolean, val days: Int)

object LicencePolicy {
    /** A check older than this is repeated at the next natural moment (app opened, song changed). */
    const val STALE_AFTER = 3_600L

    /** Longest an activated phone plays without reaching the server. Matches the server's session lifetime. */
    const val MAX_OFFLINE = 30L * 86_400L

    fun now(record: LicenceRecord, wall: Long) = maxOf(wall, record.seenAt)

    /** Null means playback is allowed on the strength of the stored answer. */
    fun localBlock(record: LicenceRecord?, wall: Long): Block? {
        if (record == null) return Block.NEEDS_KEY
        record.block?.let { return it }
        val now = now(record, wall)
        return when {
            now >= record.until -> Block.EXPIRED
            now - record.verifiedAt > MAX_OFFLINE -> Block.RECHECK
            else -> null
        }
    }

    fun isStale(record: LicenceRecord?, wall: Long) =
        record == null || now(record, wall) - record.verifiedAt >= STALE_AFTER

    /** The server said "not premium": work out which screen that is. */
    fun denial(previous: LicenceRecord?, serverUntil: Long, serverNow: Long, keys: List<ServerKey>?): Block {
        val mine = previous?.key.orEmpty()
        if (mine.isNotEmpty() && keys?.any { it.key == mine && it.revoked } == true) return Block.REVOKED
        if (previous?.block == Block.REVOKED && serverUntil == 0L) return Block.REVOKED
        val before = previous?.until ?: 0L
        // Time was still left and the server took it away.
        if (before > serverNow && serverUntil < before) return Block.REVOKED
        if (maxOf(before, serverUntil) > 0L) return Block.EXPIRED
        return if (keys?.any { it.used && it.revoked } == true) Block.REVOKED else Block.NEEDS_KEY
    }

    /** The server refused [typed]. Returns REVOKED or EXPIRED for the user's own old keys, else null (invalid). */
    fun rejectedKey(typed: String, keys: List<ServerKey>?, serverNow: Long): Block? {
        val key = keys?.firstOrNull { it.key == typed } ?: return null
        return when {
            key.revoked -> Block.REVOKED
            key.used && key.expires in 1..serverNow -> Block.EXPIRED
            else -> null
        }
    }

    /** Keeps only letters and digits and groups them as XXXX-XXXX-XXXX. */
    fun formatKey(input: String): String =
        input.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(12).chunked(4).joinToString("-")
}
