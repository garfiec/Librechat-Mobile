package com.garfiec.librechat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Ported from upstream `packages/chat/src/core/parts/__tests__/origin.spec.ts`. */
class EventOriginTest {

    private fun message(trigger: MessageTrigger?, byUser: Boolean = true) = Message(
        messageId = "m",
        conversationId = "c",
        text = "Review the change.",
        isCreatedByUser = byUser,
        trigger = trigger,
    )

    private val review =
        TriggerEvent(type = "github.pull_request_review.submitted", occurredAt = "2026-11-21T10:00:00Z")
    private val subscription = TriggerSubject(kind = "subscription", id = "sub-1")

    @Test
    fun a_pull_request_event_names_the_item_and_its_actor() {
        val origin = EventOrigin.of(
            message(
                MessageTrigger(
                    event = review,
                    subject = subscription,
                    detail = TriggerDetail(repo = "acme/app", number = 12, actor = "octo", url = "https://github.com/acme/app/pull/12"),
                ),
            ),
        )
        assertEquals(
            EventOrigin.Item(
                type = review.type!!,
                at = review.occurredAt,
                item = "acme/app#12",
                pull = true,
                actor = "octo",
                url = "https://github.com/acme/app/pull/12",
                count = null,
                mixed = false,
                automationId = "sub-1",
            ),
            origin,
        )
    }

    @Test
    fun a_batch_counts_its_events_and_a_non_web_address_is_not_linked() {
        val origin = EventOrigin.of(
            message(
                MessageTrigger(
                    event = review,
                    subject = subscription,
                    detail = TriggerDetail(
                        repo = "acme/app",
                        number = 12,
                        kind = "issue",
                        actor = "octo",
                        url = "javascript:alert(1)",
                        more = listOf(TriggerDetailEvent(), TriggerDetailEvent(number = 13)),
                    ),
                ),
            ),
        ) as EventOrigin.Item
        assertEquals(3, origin.count)
        assertEquals(true, origin.mixed)
        assertEquals(false, origin.pull)
        assertNull(origin.url)
    }

    @Test
    fun a_delivery_about_no_item_is_a_posted_event() {
        val origin = EventOrigin.of(
            message(
                MessageTrigger(
                    event = TriggerEvent(type = "webhook.received", occurredAt = "2026-11-21T10:00:00Z"),
                    subject = subscription,
                    notice = TriggerNotice(kind = "invoice.paid"),
                ),
            ),
        )
        assertEquals(EventOrigin.Posted("webhook.received", "2026-11-21T10:00:00Z", "invoice.paid", automationId = "sub-1"), origin)
    }

    @Test
    fun only_a_subscription_turn_a_person_did_not_write_has_an_origin() {
        val item = TriggerDetail(item = "ENG-1")
        val schedule = MessageTrigger(
            event = review,
            subject = TriggerSubject(kind = "schedule", id = "s"),
            detail = item,
        )
        assertNull(EventOrigin.of(message(schedule)))
        val byModel = message(MessageTrigger(event = review, subject = subscription, detail = item), byUser = false)
        assertNull(EventOrigin.of(byModel))
        assertNull(EventOrigin.of(message(null)))
    }
}
