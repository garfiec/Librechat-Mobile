package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.exhibits.LiveMissing
import com.garfiec.librechat.core.model.exhibits.LiveOffer
import com.garfiec.librechat.core.model.exhibits.LiveParam
import com.garfiec.librechat.core.model.exhibits.LivePerson
import com.garfiec.librechat.core.model.exhibits.LiveQuestion
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class LiveDataMappingTest {
    private val calls = mapOf("sales" to LibraryLiveCall("crm", "query"))

    private fun line(state: LiveState, check: LiveCheck = LiveCheck.ABLE, companySignIn: Boolean = false) =
        LiveLineSource(state, calls, insideTitle = null).toLine(check, companySignIn)

    @Test
    fun `the bar offers the way out that the problem needs`() {
        val connect = line(LiveState(problems = mapOf("sales" to "needs_connection")))
        assertThat(connect.remedy).isEqualTo(LiveRemedy.CONNECT)
        assertThat(connect.subject).isEqualTo("⁨crm⁩")

        val company = LiveState(problems = mapOf("sales" to "sign_in"))
        assertThat(line(company, companySignIn = true).remedy).isEqualTo(LiveRemedy.SIGN_IN)
        assertThat(line(company).remedy).isNull()
        assertThat(line(company).line).isEqualTo(LiveLine.COMPANY)
        assertThat(line(LiveState(), LiveCheck.UNPROVEN).remedy).isEqualTo(LiveRemedy.CHECK_AGAIN)
    }

    @Test
    fun `a problem inside the page goes before the newest data`() {
        val good = LiveLineSource(LiveState(readAt = 9), calls, null)
        val bad = LiveLineSource(LiveState(problems = mapOf("sales" to "timeout"), readAt = 1), calls, "Inner")

        val (source, line) = mostUrgent(listOf(good, bad), LiveCheck.ABLE, false)!!

        assertThat(source).isSameInstanceAs(bad)
        assertThat(line.subject).isEqualTo("⁨Inner⁩ (⁨sales⁩)")
    }

    @Test
    fun `an offer is shown complete, with hidden characters written out`() {
        val question = LiveQuestion(
            user = "u1",
            maker = LivePerson("u2", "Ana"),
            publisher = LivePerson("u1", "Me"),
            stamp = "s",
            offers = listOf(
                LiveOffer(
                    name = "sales",
                    server = "crm‮",
                    tool = "query",
                    arguments = Json.parseToJsonElement("""{"filter":{"all":true},"q":"a​b"}""").jsonObject,
                    params = mapOf("n" to LiveParam("enum", values = listOf(JsonPrimitive("x"), JsonPrimitive(2)))),
                    kind = LiveOffer.KIND_SILENT,
                ),
                LiveOffer(name = "stock", server = "erp", tool = "get", kind = LiveOffer.KIND_READS),
                LiveOffer(name = "old", server = "erp", tool = "old", isAllowed = true),
            ),
            missing = listOf(LiveMissing("x", "hr", "sign_in")),
        )

        val ui = question.toUi(isAsked = true, title = "", isInside = false, outer = "")

        assertThat(ui.page).isNull()
        assertThat(ui.made).isEqualTo(LiveMaker.SOMEONE)
        assertThat(ui.publisher?.isYou).isTrue()
        assertThat(ui.missing.single().needsSignIn).isTrue()
        val (silent, reads, allowed) = ui.offers
        assertThat(silent.server).isEqualTo("⁨crm[U+202E]⁩")
        assertThat(silent.fixed.map { it.text }).containsExactly("{\n    \"all\": true\n}", "a[U+200B]b").inOrder()
        assertThat(silent.chosen.single().values).containsExactly("x", "2").inOrder()
        assertThat(silent.isSilent && silent.isNew && !silent.isSuggested).isTrue()
        assertThat(reads.isSuggested).isTrue()
        assertThat(allowed.isNew).isFalse()
        // Looking at what is allowed suggests nothing more.
        assertThat(question.toUi(false, "", false, "").offers.filter { it.isSuggested }.map { it.name }).containsExactly("old")
    }

    @Test
    fun `only a web view from Chromium 152 on may be served`() {
        assertThat(AndroidLivePageSupport.isRecentEnough("152.0.7300.4")).isTrue()
        assertThat(AndroidLivePageSupport.isRecentEnough("151.0.7200.1")).isFalse()
        assertThat(AndroidLivePageSupport.isRecentEnough(null)).isFalse()
        assertThat(AndroidLivePageSupport.isRecentEnough("beta")).isFalse()
    }
}
