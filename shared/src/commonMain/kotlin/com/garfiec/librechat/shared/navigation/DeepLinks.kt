package com.garfiec.librechat.shared.navigation

import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.core.model.code.CodeSetupAttempt
import com.garfiec.librechat.feature.chat.navigation.Chat
import com.garfiec.librechat.feature.chat.navigation.NewChat
import com.garfiec.librechat.feature.schedules.navigation.FixedRunReview
import com.garfiec.librechat.feature.schedules.navigation.ScheduleRunHistory
import com.garfiec.librechat.feature.schedules.navigation.SchedulesList
import com.garfiec.librechat.feature.settings.navigation.CodeSetup
import io.ktor.http.parseUrl

/**
 * Platform-neutral view of an incoming `librechat://` URI, so [DeepLinks.resolve] — the routing
 * decision — lives in common. Android builds it from `android.net.Uri` (`DeepLinkUriAdapter`); iOS
 * from the URL string, through [parse].
 */
data class DeepLinkUri(
    val host: String?,
    val pathSegments: List<String>,
    val query: Map<String, String>,
) {
    companion object {
        /**
         * Parses a `librechat://host/segments?query` string; null for anything else. Opaque forms
         * (`librechat:foo`) are refused here, as Android hands them over with no host and they
         * resolve to nothing there.
         */
        fun parse(raw: String): DeepLinkUri? {
            if (!raw.startsWith("${DeepLinks.SCHEME}://", ignoreCase = true)) return null
            val url = parseUrl(raw) ?: return null
            return DeepLinkUri(
                host = url.host.takeIf { it.isNotEmpty() },
                pathSegments = url.segments,
                query = url.parameters.names().associateWith { url.parameters[it].orEmpty() },
            )
        }
    }
}

/**
 * The outcome of resolving a deep link. A sealed result (not a bare `NavKey?`) so each link kind is
 * expressible: navigate, open outside the nav host, accept-but-don't-navigate, ignore.
 */
sealed interface DeepLinkResolution {
    /**
     * Navigate to [target]; logged out, the link lands on login instead. [forAccount] is honoured
     * only while that account is active; by default it refuses a mismatched account, unless
     * [offerAccountSwitch] is true to prompt the user to switch accounts.
     */
    data class Route(
        val target: NavKey,
        val forAccount: String? = null,
        /** True when a mismatched [forAccount] should prompt to switch accounts instead of dropping silently. */
        val offerAccountSwitch: Boolean = false,
    ) : DeepLinkResolution

    /**
     * A home-screen-pinned artifact. It opens in its own task outside the nav host, logged in or
     * not, since the snapshot renders from local Room.
     */
    data class ArtifactApp(val snapshotId: String) : DeepLinkResolution

    /**
     * Accepted — the app should come to the foreground — but there is nothing to place on the back
     * stack: the payload is consumed by an in-progress flow. The OAuth redirect is the case.
     * Sign-in now completes inside the app's own WebView, so nothing arrives by this route any
     * more; it stays mapped so a link from an older build returns focus instead of falling to
     * [None].
     */
    data object Consumed : DeepLinkResolution

    /** Not a link this app routes: wrong host, or a malformed / failed-validation id. */
    data object None : DeepLinkResolution
}

/**
 * Single source of truth for `librechat://` deep-link routing. Every host is declared here exactly
 * once; both platform intake (the accept / bring-to-front decision) and the nav host (back-stack
 * placement) call [resolve], so there is no second allowlist to drift out of sync.
 *
 * To add a deep-linked feature, add one [resolve] branch. Path ids validate through a [Regex];
 * query-param links read [DeepLinkUri.query]. Treat all extracted values as untrusted input — match
 * them against a strict pattern (ids) or pass them as opaque strings (never interpret as commands).
 */
object DeepLinks {
    const val SCHEME = "librechat"

    /**
     * Both a LibreChat conversationId and an artifact-shortcut snapshot id are UUIDs — the server
     * generates conversationId via uuidv4() (validated server-side with isUUID), and the snapshot id
     * is Uuid.random(). Validate strictly so a malformed segment resolves to [DeepLinkResolution.None]
     * rather than routing to a dead screen. (Not a Mongo ObjectID — that would reject every real id.)
     */
    private val UUID_PATTERN = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
    )

    /** A schedule id is `sched_<uuid>`; matched loosely by charset and length, never interpreted. */
    private val SCHEDULE_ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,80}$")

    /** Agent ids are typically `agent_<nanoid>` or custom slugs; validate charset and length strictly. */
    private val AGENT_ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,128}$")

    fun resolve(uri: DeepLinkUri): DeepLinkResolution = when (uri.host) {
        // `?message=<uuid>` opens the chat at that message. Without `?account=`, it resolves within
        // whichever account is active; a message that isn't there reports "not found".
        "conversation" -> uri.pathSegments.firstOrNull()
            ?.takeIf { UUID_PATTERN.matches(it) }
            ?.let { id ->
                val message = uri.query["message"]?.takeIf { UUID_PATTERN.matches(it) }
                val account = uri.query["account"]?.takeIf { it.isNotBlank() }
                DeepLinkResolution.Route(Chat(id, targetMessageId = message), forAccount = account)
            }
            ?: DeepLinkResolution.None

        "artifact" -> uri.pathSegments.firstOrNull()
            ?.takeIf { UUID_PATTERN.matches(it) }
            ?.let { DeepLinkResolution.ArtifactApp(it) }
            ?: DeepLinkResolution.None

        // Bare new chat (librechat://new-chat), used by the home-screen Agent Dock widget `+` button.
        "new-chat" -> DeepLinkResolution.Route(NewChat())

        // Home-screen / launcher / widget agent shortcut (`librechat://agent/<agentId>[?account=<id>]`).
        "agent" -> uri.pathSegments.firstOrNull()
            ?.takeIf { AGENT_ID_PATTERN.matches(it) }
            ?.let { id ->
                val account = uri.query["account"]?.takeIf { it.isNotBlank() }
                DeepLinkResolution.Route(
                    target = NewChat(agentId = id),
                    forAccount = account,
                    offerAccountSwitch = account != null,
                )
            }
            ?: DeepLinkResolution.None

        // Home-screen model shortcut (librechat://model?endpoint=<endpoint>&model=<model>[&spec=<spec>]): the payload
        // rides on the NewChat route so it replaces a bare landing NewChat (dedup-by-value) and re-seeds
        // even when already on the landing.
        "model" -> {
            val endpoint = uri.query["endpoint"]
            val model = uri.query["model"]
            if (!endpoint.isNullOrBlank() && !model.isNullOrBlank()) {
                val spec = uri.query["spec"]?.takeIf { it.isNotBlank() }
                val account = uri.query["account"]?.takeIf { it.isNotBlank() }
                DeepLinkResolution.Route(
                    target = NewChat(endpoint = endpoint, model = model, spec = spec),
                    forAccount = account,
                    offerAccountSwitch = account != null,
                )
            } else {
                DeepLinkResolution.None
            }
        }

        // A machine's setup request (librechat://code-setup/<attemptId>), the app's form of the
        // worker's `<server>/code/setup/<attemptId>` link. The id is 43 base64url characters; the
        // page loads it for the active account, which must be the one that started the setup.
        "code-setup" -> uri.pathSegments.firstOrNull()
            ?.let(CodeSetupAttempt::idFrom)
            ?.let { DeepLinkResolution.Route(CodeSetup(it)) }
            ?: DeepLinkResolution.None

        // The Schedules list (librechat://schedules), for a scheduled-chat notification with no chat.
        // `?account=` refuses it unless that account is active, as for a conversation.
        "schedules" -> DeepLinkResolution.Route(SchedulesList, forAccount = uri.query["account"]?.takeIf { it.isNotBlank() })

        // Scheduled runs told together (librechat://schedule-runs): the run history.
        "schedule-runs" -> DeepLinkResolution.Route(
            ScheduleRunHistory(),
            forAccount = uri.query["account"]?.takeIf { it.isNotBlank() },
        )

        // A fixed-chat run waiting on its owner (librechat://schedule-review/<scheduleId>?conversation=<uuid>).
        "schedule-review" -> {
            val scheduleId = uri.pathSegments.firstOrNull()?.takeIf { SCHEDULE_ID_PATTERN.matches(it) }
            val conversationId = uri.query["conversation"]?.takeIf { UUID_PATTERN.matches(it) }
            if (scheduleId != null && conversationId != null) {
                DeepLinkResolution.Route(
                    FixedRunReview(scheduleId = scheduleId, conversationId = conversationId),
                    forAccount = uri.query["account"]?.takeIf { it.isNotBlank() },
                )
            } else {
                DeepLinkResolution.None
            }
        }

        // OAuth redirect (librechat://oauth): token comes back via cookie, not the URI — see [Consumed].
        "oauth" -> DeepLinkResolution.Consumed

        else -> DeepLinkResolution.None
    }
}
