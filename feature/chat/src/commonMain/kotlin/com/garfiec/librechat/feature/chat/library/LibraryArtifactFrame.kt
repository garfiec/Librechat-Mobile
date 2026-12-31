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
 * `__sb_post`. About a link it passes on only what comes while the user does something in the page.
 * `exhibit/silent` says that the view page has not said hello in time.
 *
 * With [live] it checks that the web view obeys `Connection-Allowlist` (`exhibit/checked` `{isAble}`)
 * and passes each `tools/call` on as `{id, of, name, arguments, isFresh}`, `of` being
 * [PAGE_ITSELF] or the `artifactId:version` of a place's artifact; native answers with
 * `{id, answer, refresh}`, or hears `notifications/cancelled` `{id}`. Else it answers each call
 * `off` by itself, since a page waits for its answer without a limit, and native hears of the first
 * one only, with null `params`.
 *
 * It fills the places a page has for other artifacts as the web client's `connectSlots` does:
 * `exhibit/ticket` `{id, ticket}` asks native to exchange a place's ticket, and native calls
 * `__sb_fromHost` with `{id, slot, own}` (`own` is the web address of the artifact in the slot) or
 * `{id, status}`. `exhibit/lost` says that the page's address has ended while the user wants a place.
 */
internal class LibraryArtifactPage(
    val url: String,
    val origin: String,
    dark: Boolean,
    private val words: LibraryPlaceWords,
    private val live: Boolean = false,
) {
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
  var isLive = $live;
  // A frame that could not be loaded still fires `load`; one that could has said hello by then.
  var HELLO_MS = 8000, GRACE_MS = 1000;
  var silence = setTimeout(giveUp, HELLO_MS);

  function giveUp() { __sb_post({ method: 'exhibit/silent', params: null }); }
  frame.addEventListener('load', function () {
    if (port) return;
    clearTimeout(silence);
    silence = setTimeout(giveUp, GRACE_MS);
  });

  /** Without a tap or key press somewhere in the page, a script asks by itself. */
  function isActive() { return !navigator.userActivation || navigator.userActivation.isActive; }

  /** What an artifact may ask for wherever it is shown; false for any other message. [of] names it for its calls. */
  function answer(from, data, of) {
    if (!data) return false;
    if (data.method === 'tools/call') {
      if (typeof data.id !== 'number') return true;
      if (isLive && of) {
        call(from, data.id, data.params || {}, of);
        return true;
      }
      from.postMessage({ id: data.id, answer: { ok: false, code: 'off' } });
      if (!toldOfCalls && !isLive) __sb_post({ method: data.method, params: null });
      toldOfCalls = true;
      return true;
    }
    if (data.method === 'notifications/cancelled') {
      cancel(from, data.params && data.params.requestId);
      return true;
    }
    if (data.method === 'ui/open-link' || data.method === 'exhibit/link-refused') {
      if (isActive()) __sb_post({ method: data.method, params: data.params || null });
      return true;
    }
    return false;
  }

  addEventListener('message', function (event) {
    if (port || event.source !== frame.contentWindow || event.origin !== origin) return;
    if (!event.data || event.data.method !== 'exhibit/hello') return;
    clearTimeout(silence);
    var channel = new MessageChannel();
    port = channel.port1;
    port.onmessage = function (e) {
      if (answer(port, e.data, '$PAGE_ITSELF') || !e.data || passed.indexOf(e.data.method) < 0) return;
      __sb_post({ method: e.data.method, params: e.data.params || null });
    };
    port.postMessage({ method: 'ui/notifications/host-context-changed', params: contextWith() });
    frame.contentWindow.postMessage({ method: 'exhibit/connect' }, origin, [channel.port2]);
  });
$PLACES_SCRIPT
$CALLS_SCRIPT
})();
</script>
</body></html>
""".trimIndent()

    companion object {
        const val BRIDGE_NAME = "sbExhibit"

        /** `of` in a call of the page itself. */
        const val PAGE_ITSELF = "page"

        /**
         * The page's policy does not govern peer connections, and a web
         * view may not know the `Connection-Allowlist` header with which the server closes them.
         */
        private const val NO_PEER_CONNECTIONS =
            "['RTCPeerConnection','webkitRTCPeerConnection','mozRTCPeerConnection']" +
                ".forEach(function (name) { delete window[name]; });"

        /** The server's page script decides with `URL.canParse` what a link is; WebView before 120 and iOS before 17 lack it. */
        private const val CAN_PARSE =
            "if (!URL.canParse) URL.canParse = function (url, base) " +
                "{ try { new URL(url, base); return true; } catch (e) { return false; } };"

        /** Runs first in every frame. */
        const val AT_DOCUMENT_START = NO_PEER_CONNECTIONS + "\n" + CAN_PARSE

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
    var member = null;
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
      if (slot.live && slot.artifactId && typeof slot.version === 'number') member = slot.artifactId + ':' + slot.version;
      to.onmessage = function (e) {
        var data = e.data;
        if (onAgain(data) || answer(to, data, member) || slot.live || !data || data.method !== 'exhibit/report') return;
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
      if (isActive()) __sb_post({ method: method, params: null });
      return;
    }
    var to = event.ports[0];
    var params = event.data.params || {};
    if (!to || typeof params.ticket !== 'string' || params.ticket.length > MAX_CHARS) return;
    places.forEach(function (open, owner) {
      if (owner === source || owner.closed) {
        cancelAll(open);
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
 * The calls of a live page, and the check of the web view: ports of upstream
 * `client/src/components/Exhibit/bridge.ts` (`readCall`) and `live/browser.ts`. The check's two pages
 * come from the artifact origin, `closed` with the header that is to keep it from reaching LibreChat,
 * so a web view that ignores the header reaches it from both.
 */
private const val CALLS_SCRIPT = """
  var SILENCE_MS = 10000;
  /** The calls that are not answered yet, by channel: our number by the page's own. */
  var calls = new Map();

  function call(from, id, params, of) {
    var given = params.arguments;
    if (typeof params.name !== 'string' || typeof given !== 'object' || given === null) {
      from.postMessage({ id: id, answer: { ok: false, code: 'off' } });
      return;
    }
    var values = {};
    Object.keys(given).forEach(function (key) {
      if (['string', 'number', 'boolean'].indexOf(typeof given[key]) >= 0) values[key] = given[key];
    });
    var ours = calls.get(from);
    if (!ours) calls.set(from, ours = new Map());
    var number = ++lastAsk;
    ours.set(id, number);
    waiting.set(number, function (data) {
      ours.delete(id);
      from.postMessage({ id: id, answer: data.answer, refresh: data.refresh });
    });
    // Fresh only while the user does something in the page. A script alone gets what is in memory.
    var isPressed = !!navigator.userActivation && navigator.userActivation.isActive;
    __sb_post({
      method: 'tools/call',
      params: { id: number, of: of, name: params.name, arguments: values, isFresh: params.isFresh === true && isPressed }
    });
  }

  function cancel(from, id) {
    var ours = calls.get(from);
    var number = ours && ours.get(id);
    if (!number) return;
    ours.delete(id);
    waiting.delete(number);
    __sb_post({ method: 'notifications/cancelled', params: { id: number } });
  }

  function cancelAll(from) {
    var ours = calls.get(from);
    if (ours) Array.from(ours.keys()).forEach(function (id) { cancel(from, id); });
    calls.delete(from);
  }

  /** Whether a hidden page on the artifact origin could reach LibreChat; rejects when it does not say. */
  function reaches(address) {
    var probe = document.createElement('iframe');
    probe.hidden = true;
    probe.src = address;
    probe.referrerPolicy = 'no-referrer';
    return new Promise(function (resolve, reject) {
      var channel = new MessageChannel();
      var timer = setTimeout(function () { finish(reject); }, SILENCE_MS);
      function finish(settle, value) {
        clearTimeout(timer);
        removeEventListener('message', greet);
        channel.port1.close();
        probe.remove();
        settle(value);
      }
      function greet(event) {
        var target = probe.contentWindow;
        if (!target || event.source !== target || event.origin !== origin) return;
        if (event.data && event.data.method === 'exhibit/hello') {
          target.postMessage({ method: 'exhibit/check' }, origin, [channel.port2]);
        }
      }
      channel.port1.onmessage = function (e) { finish(resolve, !!e.data && e.data.isReached === true); };
      addEventListener('message', greet);
      document.body.append(probe);
    });
  }

  if (isLive) {
    Promise.all([reaches(origin + '/exhibit/check/open'), reaches(origin + '/exhibit/check/closed')]).then(
      function (reached) { return reached[0] && !reached[1]; },
      function () { return false; }
    ).then(function (isAble) { __sb_post({ method: 'exhibit/checked', params: { isAble: isAble } }); });
  }
"""

/** Hears what a [LibraryArtifactFrame] shows. */
internal fun interface LibraryFrameListener {
    /**
     * [raw] is the `{method, params}` JSON the page passed on. [reply] hands JSON back to its
     * `__sb_fromHost`. [whenPainted] runs a block once what the page holds now has been drawn, also
     * when the frame is behind another view. Both do nothing once the web view is gone.
     */
    fun onMessage(raw: String, reply: (String) -> Unit, whenPainted: (() -> Unit) -> Unit)
}

@Composable
internal expect fun LibraryArtifactFrame(
    page: LibraryArtifactPage,
    onMessage: LibraryFrameListener,
    modifier: Modifier = Modifier,
)
