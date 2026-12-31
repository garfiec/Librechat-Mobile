package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLive
import com.garfiec.librechat.core.model.exhibits.LiveCode
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Whether this device's web view may be good enough for live data. What a page has read must not
 * leave through it, which rests on the `Connection-Allowlist` header, so [LibraryArtifactPage] still
 * proves that the header works before anything is served.
 */
internal fun interface LivePageSupport {
    fun mayServe(): Boolean
}

/**
 * The live data of the page a viewer shows, and of the artifacts inside it: serves their calls and
 * says what the bar and the consent sheet show. Port of upstream `live/Live.tsx` and
 * `embed/useMembers.ts`. An artifact is in it once, however often the page shows it, and for as long
 * as the page is: what the user has answered holds until then.
 */
internal class LibraryLiveData(
    private val repository: LiveArtifactsRepository,
    private val support: LivePageSupport,
    private val era: LiveEra,
    private val scope: CoroutineScope,
    /** Loads the page again. */
    private val reload: () -> Unit,
    private val now: () -> Long,
) {
    private class Member(val ref: ArtifactVersionRef, val title: String, val live: LibraryArtifactLive, val isInside: Boolean) {
        val key = "${ref.artifactId}:${ref.version}"
        var trouble: LiveTrouble? = null
        var busy = false
        lateinit var session: LiveSession
    }

    private val _ui = MutableStateFlow<LiveDataUi?>(null)

    /** Null for a page that is not live, or that this device can't serve. */
    val ui: StateFlow<LiveDataUi?> = _ui.asStateFlow()

    /** The page is given what it asks for, once its web view has passed the check. */
    val isServed: Boolean get() = userId != null && settings != null

    private var userId: String? = null
    private var settings: LiveSettings? = null
    private var page: Pair<ArtifactVersionRef, LibraryArtifactLive>? = null
    private var pageTitle = ""
    private val members = LinkedHashMap<String, Member>()

    /** The version of each artifact that may open the sheet by itself, for as many as may. */
    private val asked = HashMap<String, Int>()
    private var memory = LiveMemory(era, now)
    private val check = MutableStateFlow(LiveCheck.CHECKING)
    private val isSeen = MutableStateFlow(false)

    /** Calls the page waits for, by its number for each. */
    private val calls = HashMap<Int, Job>()
    private var recent: Job? = null
    private val watching = ArrayList<Job>()

    /** The member whose sheet is up. It stays, whichever other one asks meanwhile. */
    private var shown: String? = null

    /** Called before the page is loaded, also when it is the same one again. */
    suspend fun show(ref: ArtifactVersionRef, title: String, live: LibraryArtifactLive?) {
        cancelCalls()
        pageTitle = title
        if (page == live?.let { ref to it }) return
        leave()
        if (live == null || !support.mayServe()) return
        userId = repository.userId()
        settings = repository.settings
        page = ref to live
        if (live.calls.isNotEmpty()) add(Member(ref, title, live, isInside = false))
    }

    /** Whether a page with [live] will be [served][isServed] once it is [shown][show]. */
    suspend fun willServe(live: LibraryArtifactLive?): Boolean =
        live != null && support.mayServe() && repository.userId() != null && repository.settings != null

    private fun leave() {
        watching.forEach(Job::cancel)
        watching.clear()
        members.values.forEach { it.session.dismiss() }
        members.clear()
        asked.clear()
        memory.clear()
        page = null
        userId = null
        settings = null
        shown = null
        check.value = LiveCheck.CHECKING
        _ui.value = null
    }

    /**
     * [slot] is what a place in the page shows. Its artifact may read live data there only when the
     * page itself is live.
     */
    fun addPlace(slot: JsonObject) {
        if (page == null) return
        val live = slot["live"]?.let { runCatching { json.decodeFromJsonElement<LibraryArtifactLive?>(it) }.getOrNull() } ?: return
        val artifactId = (slot["artifactId"] as? JsonPrimitive)?.contentOrNull ?: return
        val version = (slot["version"] as? JsonPrimitive)?.intOrNull ?: return
        val title = (slot["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        add(Member(ArtifactVersionRef(artifactId, version), title, live, isInside = true))
    }

    private fun add(member: Member) {
        val user = userId ?: return
        if (member.key in members) return
        member.session = LiveSession(
            ref = member.ref,
            userId = user,
            calls = member.live.calls,
            settings = settings,
            repository = repository,
            memory = memory,
            era = era,
            scope = scope,
            now = now,
            reload = reload,
            mayAsk = { mayAsk(member.ref) },
        )
        members[member.key] = member
        watching += member.session.state.onEach { publish() }.launchIn(scope)
        publish()
    }

    /** All together open few sheets by themselves, and one for each artifact. The rest is behind Access. */
    private fun mayAsk(ref: ArtifactVersionRef): Boolean {
        if (ref.artifactId !in asked && asked.size < MAX_ASKED) asked[ref.artifactId] = ref.version
        return asked[ref.artifactId] == ref.version
    }

    /** The page's own web view has been checked. */
    fun onChecked(isAble: Boolean) {
        check.value = if (isAble) LiveCheck.ABLE else LiveCheck.UNPROVEN
        publish()
    }

    /** Whether the user can see the page. Its calls wait until then. */
    fun setSeen(seen: Boolean) {
        isSeen.value = seen
    }

    /** A `tools/call` the page passed on: `{id, of, name, arguments, isFresh}`. */
    fun call(params: JsonObject, reply: (String) -> Unit) {
        val id = (params["id"] as? JsonPrimitive)?.intOrNull ?: return
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull ?: return
        val session = (params["of"] as? JsonPrimitive)?.contentOrNull?.let(::memberOf)?.session
        val call = LivePageCall(
            name = name,
            params = (params["arguments"] as? JsonObject).orEmpty()
                .mapNotNull { (key, value) -> (value as? JsonPrimitive)?.takeIf { it.contentOrNull != null }?.let { key to it } }
                .sortedBy { it.first }
                .toMap(),
            isFresh = (params["isFresh"] as? JsonPrimitive)?.booleanOrNull == true,
        )
        val job = scope.launch {
            isSeen.first { it }
            val answer = if (session == null || check.first { it != LiveCheck.CHECKING } != LiveCheck.ABLE) {
                LiveReply(LiveAnswer.Refused(LiveCode.OFF))
            } else {
                session.answer(call)
            }
            reply(answer.toMessage(id))
        }
        calls[id] = job
        job.invokeOnCompletion { if (calls[id] === job) calls.remove(id) }
    }

    /** `page` is the page itself, else the key of an artifact inside it. */
    private fun memberOf(of: String): Member? =
        if (of == LibraryArtifactPage.PAGE_ITSELF) members.values.firstOrNull { !it.isInside } else members[of]

    fun cancelCall(params: JsonObject) {
        (params["id"] as? JsonPrimitive)?.intOrNull?.let(calls::remove)?.cancel()
    }

    /** The page is gone, and its numbers start again. */
    fun cancelCalls() {
        calls.values.toList().forEach(Job::cancel)
        calls.clear()
    }

    fun refresh() {
        // All of them, also after one has said that it has something to load.
        val isLoading = members.values.map { it.session.refresh() }.any { it }
        recent?.cancel()
        recent = if (isLoading) {
            null
        } else {
            scope.launch {
                delay(NOTE_MS)
                recent = null
                publish()
            }
        }
        publish()
    }

    /** The web view is asked again, by loading the page again. */
    fun checkAgain() {
        check.value = LiveCheck.CHECKING
        restartAll()
        publish()
    }

    private fun restartAll() = members.values.forEach { it.session.restart() }

    /** After something has changed outside, such as a new connection of [reader]. */
    fun restart(reader: String) {
        members[reader]?.session?.restart()
    }

    /** The server the bar offers to connect to, by its own name, and the reader that needs it. */
    fun serverToConnect(): Pair<String, String>? {
        val source = mostUrgent(sources(), check.value, repository.hasCompanySignIn)?.first ?: return null
        val server = source.waitsFor(LiveCode.NEEDS_CONNECTION) ?: return null
        val reader = members.values.firstOrNull { it.session.state.value === source.state } ?: return null
        return reader.key to server
    }

    /** Opens what the user has allowed [reader] to read. */
    fun review(reader: String) {
        val member = members[reader] ?: return
        member.trouble = null
        member.session.review()
        scope.launch {
            val outcome = member.session.inquireForReview()
            member.trouble = when (outcome) {
                LiveAsked.ASKED -> null
                LiveAsked.OFF -> LiveTrouble.SWITCHED_OFF
                LiveAsked.FAILED -> LiveTrouble.SAVE_FAILED
            }
            publish()
        }
    }

    fun allow(reader: String, names: List<String>) = act(reader) { session ->
        when (session.allow(names)) {
            LiveSaved.SAVED -> null
            LiveSaved.CHANGED -> LiveTrouble.CHANGED
            LiveSaved.FAILED -> LiveTrouble.SAVE_FAILED
        }
    }

    fun withdraw(reader: String) = act(reader) { session ->
        if (session.withdraw()) null else LiveTrouble.WITHDRAW_FAILED
    }

    private fun act(reader: String, work: suspend (LiveSession) -> LiveTrouble?) {
        val member = members[reader]?.takeUnless { it.busy } ?: return
        member.busy = true
        member.trouble = null
        publish()
        scope.launch {
            try {
                member.trouble = work(member.session)
            } finally {
                member.busy = false
                publish()
            }
        }
    }

    fun dismiss(reader: String) {
        val member = members[reader]?.takeUnless { it.busy } ?: return
        member.trouble = null
        member.session.dismiss()
    }

    private fun sources() = members.values.map { member ->
        LiveLineSource(member.session.state.value, member.live.calls, insideTitle = member.title.takeIf { member.isInside })
    }

    private fun publish() {
        val (_, line) = mostUrgent(sources(), check.value, repository.hasCompanySignIn) ?: return
        val waiting = members.values.filter { it.session.state.value.dialog != null }
        val asking = waiting.firstOrNull { it.key == shown } ?: waiting.firstOrNull()
        shown = asking?.key
        _ui.value = line.let { if (recent != null) LiveDataUi(LiveLine.RECENT) else it }.copy(
            readers = members.values.map { LiveReaderRow(it.key, titleOf(it.title)) },
            canRefresh = check.value == LiveCheck.ABLE && members.values.any { it.session.state.value.end == null },
            consent = asking?.toConsent(),
        )
    }

    private fun Member.toConsent(): LiveConsentUi {
        val state = session.state.value
        val isAsked = state.dialog == LiveDialog.PAGE
        return LiveConsentUi(
            reader = key,
            isAsked = isAsked,
            question = state.question?.toUi(isAsked, title, isInside, outer = pageTitle),
            trouble = trouble,
            busy = busy,
        )
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        const val MAX_ASKED = 3
        const val NOTE_MS = 4_000L
    }
}

private fun LiveReply.toMessage(id: Int): String = buildJsonObject {
    put("id", id)
    putJsonObject("answer") {
        when (val given = answer) {
            is LiveAnswer.Result -> {
                put("ok", true)
                put("result", given.result)
            }
            is LiveAnswer.Refused -> {
                put("ok", false)
                put("code", given.code)
            }
        }
    }
    refresh?.let { put("refresh", it) }
}.toString()
