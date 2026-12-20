package com.garfiec.librechat.web.demo

import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.side_chat_recap_prompt
import com.garfiec.librechat.feature.chat.viewmodel.SideChatPhase
import com.garfiec.librechat.feature.chat.viewmodel.SideChatState
import com.garfiec.librechat.feature.chat.viewmodel.SideChatSummary
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

/**
 * One chat's side chats, as the app's `SideChatDelegate` keeps them, answered from a script: Recap
 * gets [recap], a question that asks for a summary gets it too, and anything else gets [SideFallback].
 * [tip] is the chat's latest finished reply; a side chat whose first answer saw another one is read-only.
 * [turn] makes a side question and its reply as messages, numbered by [Int] so ids never repeat.
 */
internal class DemoSideChats(
    private val scope: CoroutineScope,
    private val tip: () -> String?,
    private val recap: String,
    private val turn: (question: String, answer: String, index: Int) -> List<Message>,
) {
    private val _state = MutableStateFlow(SideChatState())
    val state: StateFlow<SideChatState> = _state.asStateFlow()
    private var job: Job? = null
    private val parked = mutableMapOf<Int, Parked>()
    private var nextId = 1
    private var nextTurn = 0

    /** The tip the shown side chat's first answer saw; null before it has one. */
    private var base: String? = null
    private var askedTip: String? = null

    fun open() {
        if (tip() != null) _state.update { it.copy(open = true) }
    }

    fun close() {
        _state.update { it.copy(open = false) }
    }

    fun ask(text: String) {
        val question = text.trim()
        val tip = tip()
        if (question.isEmpty() || tip == null || job?.isActive == true || _state.value.readOnly) return
        askedTip = tip
        val first = base == null
        _state.update {
            it.copy(
                pendingQuestion = question,
                streamingText = "",
                phase = if (first) SideChatPhase.PREPARING else SideChatPhase.ANSWERING,
                error = null,
                failedQuestion = null,
            )
        }
        job = scope.launch {
            val answer = if (question == getString(Res.string.side_chat_recap_prompt) || asksForSummary(question)) {
                recap
            } else {
                SideFallback
            }
            delay(if (first) PREPARING_MS else FIRST_TOKEN_DELAY_MS)
            _state.update { it.copy(phase = SideChatPhase.ANSWERING) }
            streamWords(answer) { shown -> _state.update { it.copy(streamingText = shown) } }
            settle()
        }
    }

    /** Keeps what streamed, as the server saves a stopped reply; with nothing yet, the question goes back to the field. */
    fun stop() {
        if (job?.isActive != true) return
        job?.cancel()
        settle()
    }

    fun newSideChat() {
        val shown = _state.value
        if (job?.isActive == true || shown.turns.isEmpty()) return
        park(shown)
        base = null
        _state.update { SideChatState(open = it.open, currentId = nextId++, others = summaries()) }
    }

    fun selectSideChat(id: Int) {
        val shown = _state.value
        if (job?.isActive == true || id == shown.currentId) return
        val target = parked.remove(id) ?: return
        if (shown.turns.isNotEmpty()) park(shown)
        base = target.base
        _state.update {
            SideChatState(
                open = it.open,
                turns = target.turns,
                currentId = id,
                readOnly = target.readOnly,
                lastActivity = target.lastActivity,
                others = summaries(),
            )
        }
    }

    /** Every side chat that saw another tip turns read-only, and stays so. */
    fun onTipChanged(tip: String?) {
        if (tip == null) return
        for (entry in parked.entries) {
            val chat = entry.value
            if (chat.base != null && chat.base != tip) entry.setValue(chat.copy(readOnly = true))
        }
        val shownStale = base != null && base != tip
        _state.update { it.copy(readOnly = it.readOnly || shownStale, others = summaries()) }
    }

    fun cancel() {
        job?.cancel()
    }

    private fun settle() {
        val shown = _state.value
        val question = shown.pendingQuestion ?: return
        if (shown.streamingText.isBlank()) {
            _state.update { it.copy(pendingQuestion = null, phase = SideChatPhase.IDLE, failedQuestion = question) }
            return
        }
        if (base == null) base = askedTip
        _state.update {
            it.copy(
                turns = it.turns + turn(question, shown.streamingText, nextTurn++),
                pendingQuestion = null,
                streamingText = "",
                phase = SideChatPhase.IDLE,
                lastActivity = Clock.System.now(),
            )
        }
        onTipChanged(tip())
    }

    private fun park(shown: SideChatState) {
        parked[shown.currentId] = Parked(base, shown.turns, shown.readOnly, shown.lastActivity)
    }

    private fun summaries(): List<SideChatSummary> = parked.entries.sortedBy { it.key }.map { (id, chat) ->
        SideChatSummary(
            id = id,
            title = chat.turns.firstOrNull { it.isCreatedByUser }?.text.orEmpty(),
            lastActivity = chat.lastActivity,
            readOnly = chat.readOnly,
        )
    }

    private data class Parked(
        val base: String?,
        val turns: List<Message>,
        val readOnly: Boolean,
        val lastActivity: Instant?,
    )
}

private fun asksForSummary(question: String): Boolean {
    val words = question.lowercase().split(Regex("[^a-z0-9]+")).toSet()
    return SummaryWords.any { it in words }
}

private val SummaryWords = listOf("recap", "summary", "summarize", "summarise", "tldr", "gist")

/** How long the app takes to make the hidden copy before a side chat's first answer. */
private const val PREPARING_MS = 600L

private const val SideFallback = "Side chats are scripted in the demo too, so I can only recap. Ask me to " +
    "**summarize**, or start a **New side chat** and tap **Recap**.\n\nIn the app, you can ask anything about " +
    "the chat here, and the answer never gets added to it."

/** A visitor's own chat, and a sample chat without a recap of its own. */
private const val NewChatRecap = "A new demo chat with canned answers to what you've asked so far."

/** What Recap answers in chat [id]: a sentence or two, as the app's recap prompt asks for. */
internal fun sampleRecap(id: String): String = SampleRecaps[id] ?: NewChatRecap

private val SampleRecaps = mapOf(
    // Personal
    "chocolate-bars" to "Your shopping agent ordered 40 Dubai chocolate bars overnight, so the plan is to cancel " +
        "or return them and set rules: approval before checkout, \$20 a week, max 3 of anything. It now wants " +
        "to keep one bar \"for morale\", which is fine, since that bar is really yours.",
    "dessert-table" to "You're planning a dessert table for Saturday, and the assistant asked about your guests " +
        "before suggesting what to serve.",
    "stash" to "You asked for an app to count the chocolate stash, and got a tracker with an Eat one button and " +
        "a budget bar. The agent is already over budget.",
    "car-wash" to "You asked whether to walk or drive to a car wash 50 meters away. Drive: the car has to be " +
        "there to get washed.",
    "desserts" to "You ranked the viral desserts of the last two years by hype and taste. Ube came out on top, " +
        "Dubai chocolate is best as strawberry cups, and cottage cheese ice cream came last.",
    "game-night" to "You're restocking for the week and a vegetarian-friendly game night for six, under \$100. " +
        "The list comes to about \$95–100, including the one Dubai chocolate bar you approved.",
    "vacuum-review" to "You're writing your robot vacuum's annual review. After the March sock incident it's " +
        "down to Needs improvement, with one goal for next year: no more socks.",
    "vacuum-pet" to "You asked whether a robot vacuum is a pet. Ruling: no, it's a roommate that does chores, " +
        "keeps odd hours and eats socks.",
    "agent-rules" to "You wanted your shopping agent to stop saying yes to upsells. Three rules: only what's on " +
        "the list, never more than three of anything, and ignore \"customers also bought\".",
    "shopping-rules" to "You asked for a flowchart of what your agent checks before buying anything. It's drawn, " +
        "down to the loop where the agent apologizes, then negotiates.",
    "pistachio" to "You needed a stand-in for pistachio cream in a Dubai-style bar. Hazelnut paste is closest, " +
        "then almond butter and tahini; sunflower seed butter if it has to be nut-free.",
    "melted" to "Your agent left a Dubai bar on the dashboard and it melted. Still safe to eat, but the crunch " +
        "is gone; let the mess harden before scraping, and never use hot water.",
    "hot-car" to "You asked how long chocolate lasts in a hot car. About 13 minutes on a sunny dashboard, 40 in " +
        "a shaded footwell; the glovebox or a cooler bag buys time.",
    "haiku" to "You asked for a haiku about a Monday when the coffee machine and the AI are both still booting, " +
        "and got one.",
    "whiskers-speech" to "You're writing Mayor Whiskers' re-election speech: an orange tabby running on an " +
        "on-time fish market and the Chocolate Accountability Act. Slogan: a nap in every pot.",
    "whiskers-slogans" to "You're picking lawn-sign slogans for Mayor Whiskers. \"Fresh Fish. Fair Laws. Four " +
        "More Years.\" reads best from the street.",
    // Work
    "email" to "You're softening a passive-aggressive reminder to Jordan without losing the Friday deadline. " +
        "The rewrite is a friendly reminder with an offer to help.",
    "snack-budget" to "You need an office snack budget for 15 people because the agent keeps buying Dubai " +
        "chocolate. The plan is \$300 a month, with chocolate as a \$50 Friday treat.",
    "overdue" to "You wanted a spreadsheet formula that flags invoices unpaid more than 30 days past due. It " +
        "goes in column E, with red conditional formatting on top.",
    "ooo" to "You wanted an out-of-office for a week off that isn't boring. There are three versions, from warm " +
        "to bold, all sending urgent things to Priya.",
    "decline" to "You asked how to decline a meeting politely. Decline early, give a one-line reason, and offer " +
        "something smaller, like reading the notes.",
    "offsite" to "You're planning a one-day offsite for 12 with no slides. It runs 9:30 to 4:30, with the hard " +
        "\"what should we stop doing?\" talk before lunch.",
    "icebreakers" to "You wanted icebreakers for colleagues who already know each other. Worst job ever and two " +
        "truths and a work lie lead the list; no trust falls.",
    "slides" to "You're making slide titles less boring. Say the point instead of the topic, like \"Sign-ups " +
        "grew 18% while costs stayed flat\" for \"Q3 Results\".",
    // Family
    "bedtime" to "A bedtime story: the lighthouse went dark because Gus the seagull fell asleep, so Mayor " +
        "Whiskers helped him light it and they watched every boat come home.",
    "solar" to "You asked for something Maya can show at her science fair. It's a 3D solar system she can spin, " +
        "with a fact about each planet.",
    "sky" to "You asked why the sky is blue, for a 7-year-old. Air bounces blue light around the most, and by " +
        "sunset the blue has bounced away, so it turns red.",
    "dinner" to "You needed dinner from eggs, spinach, onion, feta and leftover rice. The fastest pick is a " +
        "15-minute spinach and feta fried rice.",
    "chores" to "You made a chore chart for Maya (8) and Leo (11), with a row for the robot vacuum. Floors get " +
        "tidied before it runs, so no more socks.",
    "party" to "You're planning a two-hour party at home for ten 9-year-olds: scavenger hunt, pizza, cake, " +
        "freeze dance. Step one is recruiting a second adult.",
    "snacks" to "You wanted road-trip snacks for the kids that won't melt. Pretzels, fruit, cheese sticks and " +
        "plain granola bars are in; anything chocolate-coated stays home.",
    "car-games" to "You wanted screen-free games for a long drive. Six ideas, from the alphabet game to the " +
        "quiet game for the last hour.",
)
