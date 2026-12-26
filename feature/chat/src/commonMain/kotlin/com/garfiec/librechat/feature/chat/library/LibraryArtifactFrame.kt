package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.garfiec.librechat.feature.chat.components.mcpapp.McpAppRelayPage
import io.ktor.http.Url

/**
 * The page that hosts a library artifact's signed address. The server's view page
 * (`client/public/exhibit/view.js`) draws the artifact only for a parent on one of the app's own
 * origins, so this page loads at [origin], the server's, and frames [url]. It answers the view
 * page's `exhibit/hello` with a channel as the web client's `connectFrame` does, and passes on
 * what comes back (`ui/notifications/initialized`, `exhibit/failed`, `exhibit/report`,
 * `ui/open-link`, `exhibit/link-refused`) as `{method, params}` JSON through the native bridge's
 * `__sb_post`. Each `tools/call` of a live page is answered `off`, since a page waits for its answer
 * without a limit; native hears of the first one only.
 */
internal class LibraryArtifactPage(val url: String, val origin: String, dark: Boolean) {
    private val context = """{"theme":"${if (dark) "dark" else "light"}","styles":{"variables":{}}}"""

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
  var origin = new URL(${McpAppRelayPage.inlineScriptString(url)}).origin;
  var context = $context;
  var port = null;
  var passed = ['ui/notifications/initialized', 'exhibit/failed', 'exhibit/report', 'ui/open-link', 'exhibit/link-refused'];
  var toldOfCalls = false;
  addEventListener('message', function (event) {
    if (port || event.source !== frame.contentWindow || event.origin !== origin) return;
    if (!event.data || event.data.method !== 'exhibit/hello') return;
    var channel = new MessageChannel();
    port = channel.port1;
    port.onmessage = function (e) {
      var data = e.data;
      if (data && data.method === 'tools/call') {
        if (typeof data.id === 'number') port.postMessage({ id: data.id, answer: { ok: false, code: 'off' } });
        if (!toldOfCalls) __sb_post({ method: data.method, params: null });
        toldOfCalls = true;
        return;
      }
      if (!data || passed.indexOf(data.method) < 0) return;
      __sb_post({ method: data.method, params: data.params || null });
    };
    port.postMessage({ method: 'ui/notifications/host-context-changed', params: context });
    frame.contentWindow.postMessage({ method: 'exhibit/connect' }, origin, [channel.port2]);
  });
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

        private fun attribute(value: String): String =
            value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
    }
}

/** Draws [page]; [onMessage] gets each `{method, params}` JSON the page passed on. */
@Composable
internal expect fun LibraryArtifactFrame(page: LibraryArtifactPage, onMessage: (String) -> Unit, modifier: Modifier = Modifier)
