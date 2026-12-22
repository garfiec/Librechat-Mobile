package com.garfiec.librechat.feature.chat.components.mcpapp

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.mcp.McpAppCspDeclaration
import com.garfiec.librechat.core.model.mcp.buildMcpAppCspPolicy
import kotlinx.serialization.json.JsonPrimitive

/**
 * The page an App runs inside: an empty shell plus the relay script, a port of the inner-frame
 * half of upstream's `client/public/mcp-sandbox.html` (registered in `scripts/mirrors.json`).
 *
 * The web loads that proxy from a dedicated origin and talks to it with `postMessage`; it only
 * ever talks to `window.parent` and its `frame-ancestors` would not list us, so the app ships its
 * own. Here the "parent" is native code: the relay posts through a bridge the platform installs
 * for the shell's origin only ([ORIGIN]), and native delivers with `__sb_fromHost(json)`.
 *
 * The App itself runs in an inner `srcdoc` frame with an opaque origin (`sandbox` from
 * [McpAppProtocol.SANDBOX_TOKENS], never `allow-same-origin`), so neither the bridge nor the relay's
 * globals reach it. Its View CSP goes in as a `<meta>` ahead of its own markup, with a bootstrap
 * that hands the relay a `MessagePort` under a nonce; the relay forwards a batch only after the
 * document on that port answers a fresh challenge, exactly as `mcp-sandbox.html` does. Nothing is fetched to build the page: it names no
 * script or stylesheet, so there is nothing to vendor.
 */
@Immutable
data class McpAppPage(
    /** The shell document, carrying the loader CSP. Load it with [BASE_URL] as its base. */
    val shellHtml: String,
    /** The relay; runs after the shell's body exists, with a platform prelude defining `__sb_post`. */
    val relayScript: String,
) {
    companion object {
        /** A synthetic origin (`.invalid` never resolves) that only the shell document has. */
        const val ORIGIN = "https://mcp-app.switchboard.invalid"
        const val BASE_URL = "$ORIGIN/"

        /** The name of the native bridge object (Android) or message handler (iOS). */
        const val BRIDGE_NAME = "switchboardHost"
    }
}

internal object McpAppRelayPage {

    fun build(csp: McpAppCspDeclaration): McpAppPage {
        val loaderCsp = buildMcpAppCspPolicy(csp, proxyLoader = true)
        val viewCsp = buildMcpAppCspPolicy(csp, proxyLoader = false)
        val shell = """
            <!doctype html>
            <html style="height:100%;margin:0">
            <head>
            <meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="${escapeAttribute(loaderCsp)}">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>*{margin:0;padding:0;box-sizing:border-box}html,body{width:100%;height:100%;overflow:hidden;background:transparent}iframe{width:100%;height:100%;border:none;display:block;background:transparent}</style>
            </head>
            <body></body>
            </html>
        """.trimIndent()
        return McpAppPage(shellHtml = shell, relayScript = RELAY_SCRIPT.replace(VIEW_CSP_TOKEN, inlineScriptString(viewCsp)))
    }

    /** The Android page: the shell with the relay inline at the end of its body. */
    fun inlinePage(page: McpAppPage, prelude: String): String =
        page.shellHtml.replace("<body></body>", "<body><script>$prelude\n${page.relayScript}</script></body>")

    /** Upstream `serializeInlineScriptString`: a JS string literal safe inside a `<script>`. */
    fun inlineScriptString(value: String): String {
        val quoted = JsonPrimitive(value).toString()
        val out = StringBuilder(quoted.length)
        for (c in quoted) {
            when (c) {
                '<', '>', '&', ' ', ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun escapeAttribute(value: String): String =
        value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    private const val VIEW_CSP_TOKEN = "/*__VIEW_CSP__*/"

    /**
     * The relay. `__sb_post(msg)` (platform prelude) reaches native; native calls
     * `__sb_fromHost(json)`. Everything else is `mcp-sandbox.html`'s logic with the parent window
     * replaced by native. Permission delegation (`allow`) is what native put in the resource-ready
     * `permissions`: the declared ones it can grant, never camera or microphone.
     */
    private val RELAY_SCRIPT = """
(function () {
  'use strict';
  var VIEW_CSP = /*__VIEW_CSP__*/;
  var SANDBOX_PREFIX = 'ui/notifications/sandbox-';
  var ATTEST_METHOD = 'ui/notifications/sandbox-frame-attest';
  var CHALLENGE_METHOD = 'ui/notifications/sandbox-frame-challenge';
  var LOAD_METHOD = 'ui/notifications/sandbox-check-load';
  var DETACH_METHOD = 'ui/notifications/sandbox-frame-detach';
  var LIVE_METHOD = 'ui/notifications/sandbox-check-view';
  var LIVE_RESULT_METHOD = 'ui/notifications/sandbox-view-checked';
  var ENDED_METHOD = 'ui/notifications/sandbox-view-ended';
  var RESOURCE_READY_METHOD = 'ui/notifications/sandbox-resource-ready';
  var PROXY_READY_METHOD = 'ui/notifications/sandbox-proxy-ready';
  var ATTEST_TTL_MS = 1200;
  var READY_RETRY_MS = 500;
  var READY_MAX_RETRIES = 20;
  var MAX_PENDING_MESSAGES = 50;
  var DEFAULT_SANDBOX = 'allow-scripts allow-forms';
  var ALLOWED_SANDBOX_TOKENS = ['allow-scripts', 'allow-forms', 'allow-pointer-lock'];

  var innerFrame = null;
  var resourceApplied = false;
  var readyInterval = null;
  var readyRetries = 0;
  var attestNonce = null;
  var pendingChallenge = null;
  var attestedAt = 0;
  var challenged = [];
  var pendingChecks = [];
  var challengedChecks = [];
  var viewPort = null;
  var challengedAt = 0;
  var loaded = false;
  var loadProof = null;
  var loadTimer = null;
  var pendingToInner = [];
  var pendingToHost = [];

  function postToHost(msg) {
    try { __sb_post(msg); } catch (e) {}
  }

  function mintNonce() {
    var bytes = new Uint8Array(16);
    crypto.getRandomValues(bytes);
    var hex = '';
    for (var i = 0; i < bytes.length; i += 1) {
      hex += ('0' + bytes[i].toString(16)).slice(-2);
    }
    return hex;
  }

  // Each injected document owns a MessagePort. Its WindowProxy survives navigation, but the port
  // ends with the old document. The nonce authenticates only the port's first transfer.
  function frameUsable() { return !!innerFrame && !!innerFrame.contentWindow; }
  function attestFresh() { return Date.now() - attestedAt < ATTEST_TTL_MS; }

  function enqueue(queue, msg) {
    if (queue.length >= MAX_PENDING_MESSAGES) { queue.shift(); }
    queue.push(msg);
  }

  // A batch is frozen before its challenge goes out: anything arriving during the round trip needs
  // a proof of its own, so a replacement document never rides an earlier proof.
  function challenge() {
    if (!viewPort || pendingChallenge) return;
    challenged = pendingToHost;
    challengedChecks = pendingChecks;
    pendingToHost = [];
    pendingChecks = [];
    requestProof();
  }

  function requestProof() {
    challengedAt = Date.now();
    pendingChallenge = mintNonce();
    viewPort.postMessage({ method: CHALLENGE_METHOD, challenge: pendingChallenge });
  }

  function receiveProof(event) {
    if (loadProof != null && event.data === loadProof) {
      clearTimeout(loadTimer);
      loadProof = null;
      return;
    }
    if (!pendingChallenge || event.data !== pendingChallenge) return;
    if (Date.now() - challengedAt >= ATTEST_TTL_MS) { requestProof(); return; }
    pendingChallenge = null;
    attestedAt = Date.now();
    for (var i = 0; i < challenged.length; i += 1) { postToHost(challenged[i]); }
    for (var j = 0; j < challengedChecks.length; j += 1) {
      postToHost({ jsonrpc: '2.0', method: LIVE_RESULT_METHOD, params: { id: challengedChecks[j] } });
    }
    challenged = [];
    challengedChecks = [];
    var toInner = pendingToInner;
    pendingToInner = [];
    for (var k = 0; k < toInner.length; k += 1) { viewPort.postMessage({ message: toInner[k] }); }
    if (pendingToHost.length || pendingChecks.length) challenge();
  }

  function isBestEffortNotification(message) {
    return !Object.prototype.hasOwnProperty.call(message, 'id') &&
      (message.method === 'notifications/message' ||
        message.method === 'notifications/tools/list_changed' ||
        message.method === 'ui/notifications/size-changed');
  }

  function endView(reason) {
    if (!innerFrame) return;
    var frame = innerFrame;
    innerFrame = null;
    attestNonce = null;
    frame.remove();
    clearTimeout(loadTimer);
    loadProof = null;
    attestedAt = 0;
    pendingChallenge = null;
    challenged = [];
    challengedChecks = [];
    pendingChecks = [];
    pendingToInner = [];
    pendingToHost = [];
    if (viewPort) viewPort.close();
    viewPort = null;
    postToHost({ jsonrpc: '2.0', method: ENDED_METHOD, params: reason ? { reason: reason } : {} });
  }

  function stopReadyInterval() {
    if (readyInterval) { clearInterval(readyInterval); readyInterval = null; }
  }

  function notifyReady() {
    postToHost({ jsonrpc: '2.0', method: PROXY_READY_METHOD, params: { documentPort: true } });
    readyInterval = setInterval(function () {
      if (innerFrame || readyRetries >= READY_MAX_RETRIES) { stopReadyInterval(); return; }
      readyRetries += 1;
      postToHost({ jsonrpc: '2.0', method: PROXY_READY_METHOD, params: { documentPort: true } });
    }, READY_RETRY_MS);
  }

  window.__sb_fromHost = function (raw) {
    var msg;
    try { msg = typeof raw === 'string' ? JSON.parse(raw) : raw; } catch (e) { return; }
    if (!msg || msg.jsonrpc !== '2.0') return;
    if (msg.method === RESOURCE_READY_METHOD) {
      stopReadyInterval();
      createInnerFrame(msg.params || {});
      return;
    }
    if (msg.method === LIVE_METHOD) {
      if (viewPort && msg.params && typeof msg.params.id === 'string') {
        enqueue(pendingChecks, msg.params.id);
        challenge();
      }
      return;
    }
    if (!frameUsable()) return;
    if (!viewPort || !attestFresh()) { enqueue(pendingToInner, msg); challenge(); return; }
    viewPort.postMessage({ message: msg });
  };

  window.addEventListener('message', function (event) {
    var msg;
    try { msg = typeof event.data === 'string' ? JSON.parse(event.data) : event.data; } catch (e) { return; }
    if (!msg || msg.jsonrpc !== '2.0') return;
    var attested = !!attestNonce && !!msg.params && msg.params.nonce === attestNonce;
    // Navigation can change the event source before a queued pagehide is delivered.
    if (msg.method === DETACH_METHOD && attested) {
      attestNonce = null;
      endView();
      return;
    }
    if (!frameUsable() || event.source !== innerFrame.contentWindow) return;
    if (msg.method === ATTEST_METHOD && attested && !viewPort && event.ports.length === 1) {
      viewPort = event.ports[0];
      viewPort.onmessage = receiveProof;
      challenge();
      return;
    }
    if (typeof msg.method === 'string' && msg.method.indexOf(SANDBOX_PREFIX) === 0) return;
    if (!viewPort) return;
    if (pendingToHost.length >= MAX_PENDING_MESSAGES) {
      if (isBestEffortNotification(msg)) return;
      var notification = pendingToHost.findIndex(isBestEffortNotification);
      if (notification >= 0) {
        pendingToHost.splice(notification, 1);
      } else {
        endView('overloaded');
        return;
      }
    }
    pendingToHost.push(msg);
    challenge();
  });

  function buildBootstrap(nonce) {
    return (
      '<script>(function(){var C=new MessageChannel(),P=parent;' +
      'C.port1.onmessage=function(e){var d=e.data;if(d.method===' + JSON.stringify(CHALLENGE_METHOD) +
      '){C.port1.postMessage(d.challenge)}else if(d.message){' +
      'dispatchEvent(new MessageEvent("message",{data:d.message,source:P,origin:' +
      JSON.stringify(window.location.origin) + '}))}};' +
      'addEventListener("message",function(e){if(e.source===P&&e.data&&e.data.method===' +
      JSON.stringify(LOAD_METHOD) + ')C.port1.postMessage(e.data.challenge)});' +
      'P.postMessage({jsonrpc:"2.0",method:' + JSON.stringify(ATTEST_METHOD) +
      ',params:{nonce:' + JSON.stringify(nonce) + '}},"*",[C.port2]);' +
      'addEventListener("pagehide",function(){C.port1.close();P.postMessage({jsonrpc:"2.0",method:' +
      JSON.stringify(DETACH_METHOD) + ',params:{nonce:' + JSON.stringify(nonce) +
      '}},"*")},{capture:true});})();<\/script>'
    );
  }

  // An opaque View has no origin to keep storage for, so document.cookie, localStorage and
  // sessionStorage throw there and an unguarded App crashes before it renders. Each View gets
  // in-memory stand-ins for only what throws: never shared, never persisted, the frame stays opaque.
  // Runs right after the bootstrap, ahead of any App script.
  function buildStorageStandIns() {
    return (
      '<script>(function(){' +
      'function blocked(read){try{read();return false}catch(e){return true}}' +
      'function memoryStorage(){var items=Object.create(null);' +
      'var api={getItem:function(k){k=String(k);return k in items?items[k]:null},' +
      'setItem:function(k,v){items[String(k)]=String(v)},' +
      'removeItem:function(k){delete items[String(k)]},' +
      'clear:function(){items=Object.create(null)},' +
      'key:function(i){var keys=Object.keys(items);var n=Math.trunc(Number(i));' +
      'return n>=0&&n<keys.length?keys[n]:null}};' +
      'return new Proxy({},{get:function(t,p){if(p==="length")return Object.keys(items).length;' +
      'if(Object.prototype.hasOwnProperty.call(api,p))return api[p];' +
      'if(typeof p==="string"&&p in items)return items[p];' +
      'if(p===Symbol.toStringTag)return"Storage";return t[p]},' +
      'set:function(t,p,v){if(typeof p==="string")items[p]=String(v);return true},' +
      'deleteProperty:function(t,p){if(typeof p==="string")delete items[p];return true},' +
      'has:function(t,p){return p==="length"||Object.prototype.hasOwnProperty.call(api,p)||' +
      '(typeof p==="string"&&p in items)||p in t},' +
      'ownKeys:function(){return Object.keys(items)},' +
      'getOwnPropertyDescriptor:function(t,p){if(typeof p==="string"&&p in items)' +
      'return{value:items[p],enumerable:true,configurable:true,writable:true};return undefined}})}' +
      '["localStorage","sessionStorage"].forEach(function(name){' +
      'if(blocked(function(){return window[name]})){' +
      'try{Object.defineProperty(window,name,{value:memoryStorage(),configurable:true,enumerable:true})}' +
      'catch(e){}}});' +
      'if(blocked(function(){return document.cookie})){var jar=Object.create(null);' +
      'function prune(now){Object.keys(jar).forEach(function(k){' +
      'var e=jar[k];if(e.exp!==null&&e.exp<=now)delete jar[k]})}' +
      'try{Object.defineProperty(Document.prototype,"cookie",{configurable:true,enumerable:true,' +
      'get:function(){prune(Date.now());' +
      'return Object.keys(jar).map(function(k){return k+"="+jar[k].val}).join("; ")},' +
      'set:function(v){var parts=String(v).split(";");var pair=parts[0];' +
      'var i=pair.indexOf("=");if(i<1)return;' +
      'var k=pair.slice(0,i).trim();if(!k)return;var val=pair.slice(i+1).trim();' +
      'var maxAge=null,expires=null;' +
      'for(var j=1;j<parts.length;j+=1){var a=parts[j];var eq=a.indexOf("=");' +
      'var n=(eq===-1?a:a.slice(0,eq)).trim().toLowerCase();' +
      'var x=eq===-1?"":a.slice(eq+1).trim();' +
      'if(n==="max-age"&&/^-?\\d+$/.test(x))maxAge=Number(x);' +
      'else if(n==="expires"&&x){var t=Date.parse(x);if(!isNaN(t))expires=t}}' +
      'var now=Date.now();var exp=maxAge!==null?now+maxAge*1000:expires;' +
      'if(exp!==null&&exp<=now)delete jar[k];else jar[k]={val:val,exp:exp}}})}catch(e){}}' +
      '})();<\/script>'
    );
  }

  function buildViewInjection(nonce) {
    var meta = document.createElement('meta');
    meta.httpEquiv = 'Content-Security-Policy';
    meta.content = VIEW_CSP;
    return meta.outerHTML + buildBootstrap(nonce) + buildStorageStandIns();
  }

  function createInnerFrame(params) {
    if (typeof VIEW_CSP !== 'string' || resourceApplied || typeof params.html !== 'string') return;
    resourceApplied = true;
    attestNonce = mintNonce();
    innerFrame = document.createElement('iframe');
    var frame = innerFrame;
    var requested = String(params.sandbox || DEFAULT_SANDBOX).split(/\s+/).filter(Boolean);
    var granted = ALLOWED_SANDBOX_TOKENS.filter(function (t) { return requested.indexOf(t) !== -1; });
    innerFrame.setAttribute('sandbox', granted.length > 0 ? granted.join(' ') : DEFAULT_SANDBOX);
    var allowParts = [];
    var permissions = params.permissions;
    if (permissions && typeof permissions === 'object') {
      if (permissions.geolocation) allowParts.push('geolocation');
      if (permissions.clipboardWrite) allowParts.push('clipboard-write');
    }
    if (allowParts.length > 0) { innerFrame.setAttribute('allow', allowParts.join('; ')); }
    innerFrame.srcdoc = injectIntoHead(params.html, buildViewInjection(attestNonce));
    innerFrame.style.cssText = 'width:100%;height:100%;border:none;display:block';
    frame.addEventListener('load', function () {
      if (innerFrame !== frame) return;
      if (loaded) { attestNonce = null; endView(); return; }
      loaded = true;
      // A successor may be the first document to reach load: challenge the document now in the
      // WindowProxy and require the answer on the port.
      loadProof = mintNonce();
      frame.contentWindow.postMessage({ method: LOAD_METHOD, challenge: loadProof }, '*');
      loadTimer = setTimeout(function () { attestNonce = null; endView(); }, 5000);
    });
    document.body.appendChild(innerFrame);
  }

  function findTagEnd(html, at) {
    var quote = '';
    for (var i = at + 1; i < html.length; i += 1) {
      var ch = html[i];
      if (quote) { if (ch === quote) { quote = ''; } continue; }
      if (ch === '"' || ch === "'") { quote = ch; continue; }
      if (ch === '>') { return i; }
    }
    return -1;
  }

  function isTagAt(lower, at, name) {
    if (lower.substr(at, name.length + 1) !== '<' + name) return false;
    var after = lower[at + name.length + 1];
    return after === undefined || after === '>' || after === '/' || /\s/.test(after);
  }

  function findDocumentInjectionPoint(html) {
    var lower = html.toLowerCase();
    var at = 0;
    var fallbackAt = 0;
    var sawDoctype = false;
    var sawHtml = false;
    if (lower.charCodeAt(0) === 0xfeff) { at = 1; fallbackAt = 1; }
    while (at < lower.length) {
      while (at < lower.length && /\s/.test(lower[at])) { at += 1; }
      fallbackAt = at;
      if (at >= lower.length) return fallbackAt;
      if (lower.substr(at, 4) === '<!--') {
        var close = lower.indexOf('-->', at + 4);
        if (close === -1) return fallbackAt;
        at = close + 3;
        fallbackAt = at;
        continue;
      }
      if (!sawDoctype && !sawHtml && isTagAt(lower, at, '!doctype')) {
        var end = findTagEnd(lower, at);
        if (end === -1) return fallbackAt;
        sawDoctype = true;
        at = end + 1;
        fallbackAt = at;
        continue;
      }
      if (!sawHtml && isTagAt(lower, at, 'html')) {
        var htmlEnd = findTagEnd(lower, at);
        if (htmlEnd === -1) return fallbackAt;
        sawHtml = true;
        at = htmlEnd + 1;
        fallbackAt = at;
        continue;
      }
      if (isTagAt(lower, at, 'head')) {
        var headEnd = findTagEnd(lower, at);
        return headEnd === -1 ? fallbackAt : headEnd + 1;
      }
      return fallbackAt;
    }
    return fallbackAt;
  }

  function injectIntoHead(html, injection) {
    var at = findDocumentInjectionPoint(html);
    return html.slice(0, at) + injection + html.slice(at);
  }

  notifyReady();
})();
""".trimStart()
}
