package com.garfiec.librechat.feature.skills.viewmodel

import com.garfiec.librechat.core.common.DetectedBackend
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** [readOnlySyncSource]: the note that stands where Edit was on a synced skill. */
class SkillDetailSyncedSourceTest {

    private val gated = DetectedBackend("0.8.10-rc1")

    @Test
    fun `a synced skill names its source where the server refuses its edits`() {
        assertThat(readOnlySyncSource("github") { gated }).isEqualTo(SkillSyncSource.GITHUB)
        assertThat(readOnlySyncSource("notion") { gated }).isEqualTo(SkillSyncSource.NOTION)
        assertThat(readOnlySyncSource("sharepoint") { gated }).isEqualTo(SkillSyncSource.OTHER)
    }

    @Test
    fun `an older server still takes the edit so no note shows`() {
        assertThat(readOnlySyncSource("github") { DetectedBackend("0.8.9") }).isNull()
        assertThat(readOnlySyncSource("github") { null }).isNull()
    }

    @Test
    fun `inline, deployment and marketplace skills are not synced`() {
        assertThat(readOnlySyncSource(null) { gated }).isNull()
        assertThat(readOnlySyncSource("inline") { gated }).isNull()
        assertThat(readOnlySyncSource("deployment") { gated }).isNull()
        assertThat(readOnlySyncSource("marketplace") { gated }).isNull()
    }
}
