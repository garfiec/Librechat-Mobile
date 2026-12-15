package com.garfiec.librechat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EventChatSourceTest {

    private val subscription = TriggerSubject(kind = "subscription", id = "sub-1")

    private fun trigger(type: String?, detail: TriggerDetail? = TriggerDetail(item = "x"), notice: TriggerNotice? = null) =
        MessageTrigger(event = TriggerEvent(type = type), subject = subscription, detail = detail, notice = notice)

    @Test
    fun the_event_type_names_the_service() {
        assertEquals(EventChatSource.GITHUB, EventChatSource.of(trigger("github.issues.opened")))
        assertEquals(EventChatSource.LINEAR, EventChatSource.of(trigger("linear.comment.create")))
        assertEquals(EventChatSource.WEBHOOK, EventChatSource.of(trigger("webhook.received", detail = null)))
        assertEquals(EventChatSource.OTHER, EventChatSource.of(trigger("jira.issue.created")))
    }

    @Test
    fun an_event_about_no_item_is_a_webhook() {
        val posted = trigger("custom.ping", detail = null, notice = TriggerNotice("invoice.paid"))
        assertEquals(EventChatSource.WEBHOOK, EventChatSource.of(posted))
    }

    @Test
    fun a_turn_no_subscription_started_has_no_source() {
        assertNull(EventChatSource.of(MessageTrigger(event = TriggerEvent("schedule.run"), subject = TriggerSubject(kind = "schedule"))))
        assertNull(EventChatSource.of(MessageTrigger(subject = subscription)))
    }
}
