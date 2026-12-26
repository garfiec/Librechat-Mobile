package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.garfiec.librechat.feature.chat.components.mcpapp.McpAppRelayPage
import io.ktor.http.Url

/** What the places in a page for other artifacts say, in the user's language. */
internal data class LibraryPlaceWords(
    /** For every reason there is: nobody learns whether there is such an artifact. */
    val absent: String,
    val failed: String,
    val again: String,
    /** The artifact needs scripts that a page with live data doesn't run. */
    val strict: String,
    /** In the places of an artifact that is itself in a place. */
    val nested: String,
)

/**
 * The page that hosts a library artifact's signed address. The server's view page
 * (`client/public/exhibit/view.js`) draws the artifact only for a parent on one of the app's own
 * origins, so this page loads at [origin], the server's, and frames [url]. It answers the view
 * page's `exhibit/hello` with a channel as the web client's `connectFrame` does, and passes on
 * what comes back (`ui/notifications/initialized`, `exhibit/failed`, `exhibit/report`,
 * `ui/open-link`, `exhibit/link-refused`) as `{method, params}` JSON through the native bridge's
 * `__sb_post`. Each `tools/call` of a live page is answered `off`, since a page waits for its answer
 * without a limit; native hears of the first one only.
 *
 * It fills the places a page has for other artifacts as the web client's `connectSlots` does:
 * `exhibit/ticket` `{id, ticket}` asks native to exchange a place's ticket, and native calls
 * `__sb_fromHost` with `{id, slot, own}` (`own` is the web address of the artifact in the slot) or
 * `{id, status}`. `exhibit/lost` says that the page's address has ended while the user wants a place.
 */
internal class LibraryArtifactPage(val url: String, val origin: String, dark: Boolean, private val words: LibraryPlaceWords) {
    private val theme = if (dark) "dark" else "light"

    fun html(prelude: String): String = """
<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:transparent}iframe{border:0;width:100%;height:100%;display:block}</style>
</head><body>
<iframe id="f" referrerpolicy="no-referrer" src="${attribute(url)}"></iframe>
<script>
$prelude
(function () {
  var frame = document.getElementById('f');
  var url = ${literal(url)};
  var origin = new URL(url).origin;
  var words = {
    absent: ${literal(words.absent)}, failed: ${literal(words.failed)}, again: ${literal(words.again)},
    strict: ${literal(words.strict)}, nested: ${literal(words.nested)}
  };
  function contextWith(nested) {
    return { theme: '$theme', styles: { variables: {} }, places: { failed: words.failed, again: words.again, nested: nested } };
  }
  var port = null;
  var passed = ['ui/notifications/initialized', 'exhibit/failed', 'exhibit/report'];
  var toldOfCalls = false;

  /** What an artifact may ask for wherever it is shown; false for any other message. */
  function answer(from, data) {
    if (!data) return false;
    if (data.method === 'tools/call') {
      if (typeof data.id === 'number') from.postMessage({ id: data.id, answer: { ok: false, code: 'off' } });
      if (!toldOfCalls) __sb_post({ method: data.method, params: null });
      toldOfCalls = true;
      return true;
    }
    if (data.method === 'ui/open-link' || data.method === 'exhibit/link-refused') {
      __sb_post({ method: data.method, params: data.params || null });
      return true;
    }
    return false;
  }

  addEventListener('message', function (event) {
    if (port || event.source !== frame.contentWindow || event.origin !== origin) return;
    if (!event.data || event.data.method !== 'exhibit/hello') return;
    var channel = new MessageChannel();
    port = channel.port1;
    port.onmessage = function (e) {
      if (answer(port, e.data) || !e.data || passed.indexOf(e.data.method) < 0) return;
      __sb_post({ method: e.data.method, params: e.data.params || null });
    };
    port.postMessage({ method: 'ui/notifications/host-context-changed', params: contextWith() });
    frame.contentWindow.postMessage({ method: 'exhibit/connect' }, origin, [channel.port2]);
  });
$PLACES_SCRIPT
})();
</script>
</body></html>
""".trimIndent()

    companion object {
        const val BRIDGE_NAME = "sbExhibit"

        /**
         * Runs first in every frame: the page's policy does not govern peer connections, and a web
         * view may not know the `Connection-Allowlist` header with which the server closes them.
         */
        const val NO_PEER_CONNECTIONS =
            "['RTCPeerConnection','webkitRTCPeerConnection','mozRTCPeerConnection']" +
                ".forEach(function (name) { delete window[name]; });"

        /** `scheme://host[:port]` of [baseUrl], or null when it can't be read. */
        fun originOf(baseUrl: String): String? = runCatching {
            val parsed = Url(baseUrl)
            val port = parsed.specifiedPort.takeIf { it != 0 && it != parsed.protocol.defaultPort }
            "${parsed.protocol.name}://${parsed.host}" + (port?.let { ":$it" } ?: "")
        }.getOrNull()

        private fun literal(value: String): String = McpAppRelayPage.inlineScriptString(value)

        private fun attribute(value: String): String =
            value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
    }
}

/**
 * Port of upstream `client/src/components/Exhibit/embed/slots.ts`, inside [LibraryArtifactPage]'s
 * script. A place's own page (`view.js` with a ticket) is two levels below the framed view page. The
 * artifact can make frames there too, so a request counts only from a frame that has the key this
 * page put in the address it led that frame to.
 */
private const val PLACES_SCRIPT = """
  var MAX_TICKETS = 20, MAX_OPEN = 60, MAX_CHARS = 1024, RETRY_MS = 5000, BUSY_MS = 60000;
  var NAME = /^[a-z]\w{0,63}$/i;
  var base = new URL('embed/', url).href;
  var places = new Map();
  /** For frames that were led to the server's page and have not asked from there yet. */
  var keys = new Map();
  var answers = new Map();
  var waiting = new Map();
  var lastAsk = 0;

  window.__sb_fromHost = function (raw) {
    var data = JSON.parse(raw);
    var done = waiting.get(data.id);
    waiting.delete(data.id);
    if (done) done(data);
  };

  /** One answer for each ticket: a page that makes the same places over and over asks once for each. */
  function exchange(ticket) {
    var kept = answers.get(ticket);
    if (kept && kept.until > Date.now()) return kept.answer;
    if (!kept && answers.size >= MAX_TICKETS) return Promise.resolve('absent');
    var entry = { until: Infinity };
    entry.answer = new Promise(function (resolve) {
      var id = ++lastAsk;
      waiting.set(id, resolve);
      __sb_post({ method: 'exhibit/ticket', params: { id: id, ticket: ticket } });
    }).then(function (data) {
      if (data.slot) return data.slot.isShown ? data : 'absent';
      if (data.status === 404) return 'absent';
      entry.until = Date.now() + (data.status === 429 ? BUSY_MS : RETRY_MS);
      return 'failed';
    });
    answers.set(ticket, entry);
    return entry.answer;
  }

  /** The frame that sent [event] when it stands where a place's page does. */
  function placeOf(event) {
    try {
      var source = event.source;
      return event.origin === 'null' && source && source.parent.parent === frame.contentWindow ? source : null;
    } catch (gone) {
      return null;
    }
  }

  function serve(to, ticket) {
    function onAgain(data) {
      if (!data || data.method !== 'exhibit/again') return false;
      var kept = answers.get(ticket);
      if (kept) kept.until = 0;
      return true;
    }
    to.onmessage = function (e) { onAgain(e.data); };
    return function show(found) {
      if (found === 'absent' || found === 'failed') {
        to.postMessage({
          method: 'exhibit/embedded',
          params: found === 'absent' ? { text: words.absent } : { text: words.failed, again: words.again }
        });
        to.postMessage({ method: 'ui/notifications/host-context-changed', params: contextWith() });
        return;
      }
      var slot = found.slot, own = found.own;
      to.onmessage = function (e) {
        var data = e.data;
        if (onAgain(data) || answer(to, data) || slot.live || !data || data.method !== 'exhibit/report') return;
        var violations = data.params && data.params.violations;
        var isStopped = Array.isArray(violations) && violations.some(function (violation) {
          return violation.url === 'inline' &&
            (violation.directive === 'script-src-elem' || violation.directive === 'script-src');
        });
        if (isStopped) to.postMessage({ method: 'exhibit/hidden', params: { text: words.strict } });
      };
      to.postMessage({
        method: 'exhibit/embedded',
        params: {
          url: slot.url, scope: slot.scope, title: slot.title, isPlain: slot.isPlain,
          links: slot.links && own ? slot.links.concat(own) : slot.links
        }
      });
      to.postMessage({
        method: 'ui/notifications/host-context-changed',
        params: contextWith(own ? { text: words.nested, url: own } : { text: words.nested })
      });
    };
  }

  /** Leads [source] to the server's page for the place, with a key only the page there can read. */
  function lead(source, name) {
    // Not randomUUID: a server on plain http is no secure context.
    var key = Array.from(crypto.getRandomValues(new Uint8Array(16))).join('-');
    keys.set(source, key);
    var given = new URLSearchParams({ failed: words.failed, again: words.again, theme: contextWith().theme, key: key });
    source.location.replace(base + name + '#' + given.toString());
  }

  addEventListener('message', function (event) {
    var method = event.data && event.data.method;
    if (method !== 'exhibit/embed' && method !== 'exhibit/lost') return;
    var source = placeOf(event);
    if (!source) return;
    if (method === 'exhibit/lost') {
      if (!navigator.userActivation || navigator.userActivation.isActive) __sb_post({ method: method, params: null });
      return;
    }
    var to = event.ports[0];
    var params = event.data.params || {};
    if (!to || typeof params.ticket !== 'string' || params.ticket.length > MAX_CHARS) return;
    places.forEach(function (open, owner) {
      if (owner === source || owner.closed) {
        open.close();
        places.delete(owner);
      }
    });
    keys.forEach(function (key, owner) { if (owner.closed) keys.delete(owner); });
    if (places.size + keys.size >= MAX_OPEN && !keys.has(source)) {
      to.close();
      return;
    }
    if (typeof params.key !== 'string' || keys.get(source) !== params.key) {
      to.close();
      if (typeof params.name === 'string' && NAME.test(params.name)) lead(source, params.name);
      return;
    }
    keys.delete(source);
    places.set(source, to);
    var show = serve(to, params.ticket);
    exchange(params.ticket).then(function (found) { if (places.get(source) === to) show(found); });
  });
"""

/**
 * Draws [page]; [onMessage] gets each `{method, params}` JSON the page passed on, with the way to
 * hand JSON back to its `__sb_fromHost`, which does nothing once the web view is gone.
 */
@Composable
internal expect fun LibraryArtifactFrame(
    page: LibraryArtifactPage,
    onMessage: (raw: String, reply: (String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
)
