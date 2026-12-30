package com.itzfallenme.katmusic.soniq

import com.itzfallenme.katmusic.data.soniq.Block
import com.itzfallenme.katmusic.data.soniq.LicencePolicy
import com.itzfallenme.katmusic.data.soniq.LicenceRecord
import com.itzfallenme.katmusic.data.soniq.ServerKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NOW = 1_800_000_000L
private const val DAY = 86_400L
private const val KEY = "AAAA-BBBB-CCCC"

class LicencePolicyTest {
    private fun record(until: Long = NOW + 100 * DAY, verified: Long = NOW, seen: Long = verified, block: Block? = null) =
        LicenceRecord(until, verified, seen, block, KEY)

    @Test fun activatedPhonePlaysOfflineUntilExpiry() {
        assertNull(LicencePolicy.localBlock(record(), NOW + 29 * DAY))
        assertEquals(Block.EXPIRED, LicencePolicy.localBlock(record(until = NOW + DAY), NOW + DAY))
        assertEquals(Block.RECHECK, LicencePolicy.localBlock(record(), NOW + 31 * DAY))
        assertEquals(Block.NEEDS_KEY, LicencePolicy.localBlock(null, NOW))
    }

    @Test fun windingTheClockBackDoesNotReviveAnExpiredLicence() {
        val seenAfterExpiry = record(until = NOW + DAY, seen = NOW + 2 * DAY)
        assertEquals(Block.EXPIRED, LicencePolicy.localBlock(seenAfterExpiry, NOW - 10 * DAY))
    }

    @Test fun serverIsAskedAgainOnlyAfterAnHour() {
        assertTrue(!LicencePolicy.isStale(record(), NOW + 3_599))
        assertTrue(LicencePolicy.isStale(record(), NOW + 3_600))
    }

    @Test fun denialIsReadAsRevokedOrExpired() {
        assertEquals(Block.REVOKED, LicencePolicy.denial(record(), 0, NOW, emptyList()))
        assertEquals(Block.EXPIRED, LicencePolicy.denial(record(until = NOW - 1), NOW - 1, NOW, emptyList()))
        assertEquals(Block.REVOKED, LicencePolicy.denial(record(), 0, NOW, listOf(ServerKey(KEY, true, NOW + DAY, true, 30))))
        assertEquals(Block.REVOKED, LicencePolicy.denial(record(block = Block.REVOKED), 0, NOW + 400 * DAY, null))
        assertEquals(Block.NEEDS_KEY, LicencePolicy.denial(null, 0, NOW, emptyList()))
    }

    @Test fun refusedKeys() {
        val keys = listOf(ServerKey("R", true, NOW + DAY, true, 30), ServerKey("E", true, NOW - DAY, false, 30))
        assertEquals(Block.REVOKED, LicencePolicy.rejectedKey("R", keys, NOW))
        assertEquals(Block.EXPIRED, LicencePolicy.rejectedKey("E", keys, NOW))
        assertNull(LicencePolicy.rejectedKey("UNKNOWN", keys, NOW))
    }

    @Test fun keyIsGroupedInFours() {
        assertEquals("K7QM-2XPA-9DLE", LicencePolicy.formatKey("k7qm 2xpa9dle--extra"))
        assertEquals("K7QM-2", LicencePolicy.formatKey("k7qm-2"))
    }
}
