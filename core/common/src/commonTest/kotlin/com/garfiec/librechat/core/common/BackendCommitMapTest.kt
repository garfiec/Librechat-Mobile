package com.garfiec.librechat.core.common

import com.garfiec.librechat.core.common.generated.BackendCommitMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies the baked commit→version table resolves known upstream release commits and that the
 * resolved strings feed [BackendVersion] correctly (rc → release line via [BackendVersion.parse]).
 * The SHAs below are immutable git tag commits, so these assertions are stable across regenerations.
 */
class BackendCommitMapTest {

    private val v087 = "9e74cc0e57b395926122bd4062c1fcedc48ed465" // v0.8.7 tag commit
    private val v087rc1 = "055585f9f1f43c71b8f883a2c89e905d124d0721" // v0.8.7-rc1 tag commit
    private val v086 = "566e20b613389600a7975fd8f7c1bffbe54f06c8" // v0.8.6 tag commit

    @Test
    fun resolvesOfficialReleaseCommit() {
        assertEquals("0.8.7", BackendCommitMap.versionForCommit(v087))
        assertEquals("OFFICIAL", BackendCommitMap.classificationForCommit(v087))
    }

    @Test
    fun resolvesPriorOfficialRelease() {
        assertEquals("0.8.6", BackendCommitMap.versionForCommit(v086))
        assertEquals("OFFICIAL", BackendCommitMap.classificationForCommit(v086))
    }

    @Test
    fun resolvesReleaseCandidateAtRcGranularity() {
        assertEquals("0.8.7-rc1", BackendCommitMap.versionForCommit(v087rc1))
        assertEquals("RC", BackendCommitMap.classificationForCommit(v087rc1))
        // Prerelease is retained and ordered: rc gates see the rc; final-only gates exclude it.
        assertEquals(BackendVersion.SemanticVersion(0, 8, 7, "rc1"), BackendVersion.parse("0.8.7-rc1"))
        assertTrue(BackendVersion.isCompatibleOrNewer("0.8.7-rc1", "0.8.7-rc1"))
        assertTrue(BackendVersion.isCompatibleOrNewer("0.8.7", "0.8.7-rc1"))
    }

    @Test
    fun resolvesCommitDates() {
        // Committer dates of immutable tag commits — stable across regenerations.
        assertEquals("2026-06-24", BackendCommitMap.dateForCommit(v087))
        assertEquals("2026-06-15", BackendCommitMap.dateForCommit(v087rc1))
        assertEquals("2026-05-31", BackendCommitMap.dateForCommit(v086))
    }

    @Test
    fun placesDevBuildsTheVersionGatesDateBefore() {
        // Same-day predecessors of landedDate rows in VERSION_GATES.md; the window must reach them.
        val rc1Dev = "7e7f559ea61c122c97a0e356f89b310102e4db6c" // 2026-10-28, before 749c1a394398
        val scheduleDev = "254c2a9b06dc33b28e6201f687a378dd7d1712db" // 2026-11-19, before 55e108b34185
        assertEquals("0.8.9-rc1", BackendCommitMap.versionForCommit(rc1Dev))
        assertEquals("2026-10-28", BackendCommitMap.dateForCommit(rc1Dev))
        assertEquals("0.8.9", BackendCommitMap.versionForCommit(scheduleDev))
        assertEquals("2026-11-19", BackendCommitMap.dateForCommit(scheduleDev))
        assertEquals("DEV", BackendCommitMap.classificationForCommit(scheduleDev))
    }

    @Test
    fun matchIsCaseInsensitive() {
        assertEquals("0.8.7", BackendCommitMap.versionForCommit(v087.uppercase()))
        assertEquals("2026-06-24", BackendCommitMap.dateForCommit(v087.uppercase()))
    }

    @Test
    fun unknownCommitResolvesNull() {
        assertNull(BackendCommitMap.versionForCommit("0000000000000000000000000000000000000000"))
        assertNull(BackendCommitMap.classificationForCommit("0000000000000000000000000000000000000000"))
        assertNull(BackendCommitMap.dateForCommit("0000000000000000000000000000000000000000"))
    }

    @Test
    fun blankCommitResolvesNull() {
        assertNull(BackendCommitMap.versionForCommit(""))
        assertNull(BackendCommitMap.versionForCommit("   "))
        assertNull(BackendCommitMap.dateForCommit(""))
    }
}
