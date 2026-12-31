package com.garfiec.librechat.feature.chat.components.artifact

import kotlinx.serialization.json.JsonPrimitive

/**
 * Builds an HTML page that renders a Mermaid diagram, with theme support. Not inline, the page is one
 * surface the diagram moves on: drag, pinch, and buttons that zoom and fit it back to the screen.
 *
 * Mermaid is the copy bundled in the app, referenced relative to the document base
 * URL the platform WebView host supplies (see `webAssetBaseUrl`).
 *
 * Uses mermaid v10 (UMD build) because v11+ ships ESM-only, which fails in
 * Android WebView's `loadDataWithBaseURL` with "Unexpected token '{'".
 */
object MermaidWebContent {

    /** `touch-action: none` leaves every finger to the script: neither web view may scroll or zoom the page. */
    private val PAN_ZOOM_STYLE = """
        #mermaid-container {
            position: fixed;
            inset: 0;
            display: block;
            overflow: hidden;
            touch-action: none;
            -webkit-user-select: none;
            user-select: none;
        }
        #mermaid-container svg { max-width: none; transform-origin: 0 0; }
        #mermaid-container:empty, #mermaid-container:empty ~ .zoom-controls { display: none; }
    """.trimIndent()

    private val PAN_ZOOM_CONTROLS = """
        <div class="zoom-controls">
            <button class="zoom-btn" aria-label="Zoom out" onclick="zoomBy(0.8)">-</button>
            <button class="zoom-btn" aria-label="Reset view" onclick="fitDiagram()">&#8634;</button>
            <button class="zoom-btn" aria-label="Zoom in" onclick="zoomBy(1.25)">+</button>
        </div>
    """.trimIndent()

    /**
     * The diagram is drawn at its own size and moved by one transform ([PAN_ZOOM_STYLE] pins its origin).
     * It opens fitted: whole, at most its own size, at the top, as a half-open sheet hides the page's lower half.
     */
    private val PAN_ZOOM_SCRIPT = """
        var MARGIN = 16, KEEP_VISIBLE = 64, MAX_ZOOM = 10;
        var svg, width, height, fitted, scale, x, y, moved = false;
        var fingers = new Map();

        function place() {
            var w = width * scale, h = height * scale, keepX = Math.min(KEEP_VISIBLE, w), keepY = Math.min(KEEP_VISIBLE, h);
            x = Math.min(innerWidth - keepX, Math.max(keepX - w, x));
            y = Math.min(innerHeight - keepY, Math.max(keepY - h, y));
            svg.style.transform = 'translate(' + x + 'px,' + y + 'px) scale(' + scale + ')';
        }
        function fitDiagram() {
            fitted = Math.min(1, (innerWidth - 2 * MARGIN) / width, (innerHeight - 2 * MARGIN) / height);
            fitted = Math.max(fitted, 0.01);
            scale = fitted;
            x = (innerWidth - width * scale) / 2;
            y = MARGIN;
            moved = false;
            place();
        }
        function zoomAt(factor, px, py) {
            var next = Math.max(fitted / 2, Math.min(Math.max(fitted, 1) * MAX_ZOOM, scale * factor));
            x = px - (px - x) * next / scale;
            y = py - (py - y) * next / scale;
            scale = next;
            moved = true;
            place();
        }
        /** About the middle of the part in view, so that a small diagram doesn't leave the screen. */
        function zoomBy(factor) {
            zoomAt(
                factor,
                (Math.max(0, x) + Math.min(innerWidth, x + width * scale)) / 2,
                (Math.max(0, y) + Math.min(innerHeight, y + height * scale)) / 2
            );
        }

        function grip() {
            var all = Array.from(fingers.values());
            var sum = all.reduce(function(a, p) { return { x: a.x + p.x, y: a.y + p.y }; }, { x: 0, y: 0 });
            return {
                x: sum.x / all.length,
                y: sum.y / all.length,
                spread: all.length > 1 ? Math.hypot(all[0].x - all[1].x, all[0].y - all[1].y) : 0
            };
        }
        function startPanZoom() {
            var surface = document.getElementById('mermaid-container');
            svg = surface.querySelector('svg');
            var box = svg.viewBox.baseVal;
            width = box && box.width || svg.getBoundingClientRect().width;
            height = box && box.height || svg.getBoundingClientRect().height;
            svg.style.maxWidth = 'none';
            svg.style.width = width + 'px';
            svg.style.height = height + 'px';
            fitDiagram();

            surface.addEventListener('pointerdown', function(e) { fingers.set(e.pointerId, { x: e.clientX, y: e.clientY }); });
            addEventListener('pointermove', function(e) {
                if (!fingers.has(e.pointerId)) return;
                var from = grip();
                fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
                var to = grip();
                x += to.x - from.x;
                y += to.y - from.y;
                zoomAt(from.spread && to.spread ? to.spread / from.spread : 1, to.x, to.y);
            });
            ['pointerup', 'pointercancel'].forEach(function(type) {
                addEventListener(type, function(e) { fingers.delete(e.pointerId); });
            });
            surface.addEventListener('wheel', function(e) {
                e.preventDefault();
                zoomAt(Math.exp(-e.deltaY / 500), e.clientX, e.clientY);
            }, { passive: false });
            addEventListener('resize', function() { if (moved) place(); else fitDiagram(); });
        }
    """.trimIndent()

    /**
     * `saveDiagram` hands the app the diagram as a file, the way [ARTIFACT_DOWNLOAD_SCRIPT] does. It draws it
     * anew with its labels as SVG text: the HTML ones on screen show in browsers only, and WebKit lets no
     * canvas with one be read. `secure` keeps the diagram's own settings from asking for those. The
     * PNG's limits are the web client's (`client/src/utils/diagram/export.ts`).
     */
    private val SAVE_SCRIPT = """
        var PNG_SCALE = 2, MAX_PNG_SIDE = 16384, MAX_PNG_PIXELS = 16777216;
        // SVG text would show these tags themselves. Breaks are drawn as such.
        var FORMATTING = /<\/?(?:b|i|strong|em|u)(?:\s[^<>]*)?\/?>/gi;

        async function drawForFile() {
            mermaid.initialize(Object.assign({}, settings, {
                htmlLabels: false,
                flowchart: { htmlLabels: false },
                secure: mermaid.mermaidAPI.defaultConfig.secure.concat('htmlLabels')
            }));
            var holder = document.createElement('div');
            holder.innerHTML = (await mermaid.render('mermaid-file', diagramCode.replace(FORMATTING, ''))).svg;
            // Mermaid escapes a label's text for HTML, which SVG text shows as it is.
            holder.querySelectorAll('text, tspan').forEach(function(label) {
                if (label.childElementCount) return;
                label.textContent = label.textContent.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');
            });
            holder.querySelectorAll('switch > foreignObject').forEach(function(label) { label.remove(); });
            var file = holder.querySelector('svg');
            var box = file.viewBox.baseVal;
            if (!box || !box.width || !box.height) box = { x: 0, y: 0, width: width, height: height };
            file.setAttribute('viewBox', [box.x, box.y, box.width, box.height].join(' '));
            file.setAttribute('width', box.width);
            file.setAttribute('height', box.height);
            file.removeAttribute('style');
            var paper = document.createElementNS('http://www.w3.org/2000/svg', 'rect');
            ['x', 'y', 'width', 'height'].forEach(function(name) { paper.setAttribute(name, box[name]); });
            paper.setAttribute('fill', getComputedStyle(document.body).backgroundColor);
            file.insertBefore(paper, file.firstChild);
            var address = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(new XMLSerializer().serializeToString(file));
            return { address: address, width: box.width, height: box.height };
        }
        async function paintPng(drawn) {
            var image = new Image();
            await new Promise(function(done, failed) { image.onload = done; image.onerror = failed; image.src = drawn.address; });
            var scale = Math.min(
                PNG_SCALE,
                MAX_PNG_SIDE / drawn.width,
                MAX_PNG_SIDE / drawn.height,
                Math.sqrt(MAX_PNG_PIXELS / (drawn.width * drawn.height))
            );
            var canvas = document.createElement('canvas');
            canvas.width = Math.max(1, Math.floor(drawn.width * scale));
            canvas.height = Math.max(1, Math.floor(drawn.height * scale));
            canvas.getContext('2d').drawImage(image, 0, 0, canvas.width, canvas.height);
            var address = canvas.toDataURL('image/png');
            if (address.indexOf('data:image/png') !== 0) throw new Error('No picture');
            return address;
        }
        async function saveDiagram(name, format) {
            var address = '';
            try {
                var drawn = await drawForFile();
                address = format === 'png' ? await paintPng(drawn) : drawn.address;
            } catch (e) { /* an empty address says that it failed */ }
            if (window.$ARTIFACT_DOWNLOAD_ANDROID_BRIDGE) {
                window.$ARTIFACT_DOWNLOAD_ANDROID_BRIDGE.save(name, address);
            } else {
                window.webkit.messageHandlers.$ARTIFACT_DOWNLOAD_IOS_HANDLER.postMessage([name, address]);
            }
        }
    """.trimIndent()

    /** What a page that has drawn its diagram is told to run, to save it as a file named after [title]. */
    fun saveCall(format: DiagramFormat, title: String): String =
        "saveDiagram(${JsonPrimitive("$title.${format.extension}")}, '${format.extension}')"

    @Suppress("LongMethod") // debt: 151 lines
    fun buildHtml(
        mermaidCode: String,
        isDarkTheme: Boolean,
        inline: Boolean = false,
        htmlLabels: Boolean = false,
    ): String {
        val theme = if (isDarkTheme) "dark" else "default"
        val bgColor = if (isDarkTheme) "#1C1B1F" else "#FFFBFE"
        val fgColor = if (isDarkTheme) "#E6E1E5" else "#1C1B1F"
        val btnBg = if (isDarkTheme) "#332D41" else "#E8DEF8"
        val bodyPadding = if (inline) "4px" else "16px"
        val controls = if (inline) "" else PAN_ZOOM_CONTROLS
        val surfaceStyle = if (inline) "" else PAN_ZOOM_STYLE
        val panZoomScript = if (inline) "" else PAN_ZOOM_SCRIPT + "\n" + SAVE_SCRIPT
        val escapedCode = mermaidCode
            .replace("\\", "\\\\")
            .replace("`", "\\`")
            .replace("$", "\\$")
            // `</script>` in the content would otherwise end this inline script and run the rest
            // as page markup. `\u003c` is the same character once the template literal is read.
            .replace("<", "\\u003c")

        return """
            <!DOCTYPE html>
            <html>
            <head>
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline' file:; style-src 'unsafe-inline'; img-src data:;">
                <style>
                    html, body { max-width: 100%; overflow-x: hidden; }
                    body {
                        margin: 0;
                        padding: $bodyPadding;
                        background: $bgColor;
                        color: $fgColor;
                        display: flex;
                        flex-direction: column;
                        align-items: center;
                        font-family: -apple-system, sans-serif;
                    }
                    #mermaid-container {
                        overflow: visible;
                        width: 100%;
                        display: flex;
                        justify-content: center;
                    }
                    #mermaid-container svg {
                        max-width: 100%;
                        height: auto;
                    }
                    $surfaceStyle
                    .zoom-controls {
                        position: fixed;
                        bottom: 12px;
                        right: 12px;
                        display: flex;
                        gap: 8px;
                        z-index: 10;
                    }
                    .zoom-btn {
                        width: 36px;
                        height: 36px;
                        border-radius: 50%;
                        border: none;
                        background: $btnBg;
                        color: $fgColor;
                        font-size: 18px;
                        cursor: pointer;
                        display: flex;
                        align-items: center;
                        justify-content: center;
                    }
                    #error-display {
                        display: none;
                        padding: 12px;
                        background: #B3261E22;
                        border: 1px solid #B3261E;
                        border-radius: 8px;
                        color: $fgColor;
                        font-family: monospace;
                        font-size: 13px;
                        white-space: pre-wrap;
                        width: 100%;
                        box-sizing: border-box;
                    }
                </style>
            </head>
            <body>
                <div id="mermaid-container"></div>
                <div id="error-display"></div>
                $controls
                <script>
                    // Polyfills for older Android WebView (Chrome 91 on API 31)
                    if (typeof structuredClone === 'undefined') {
                        window.structuredClone = function(obj) {
                            return JSON.parse(JSON.stringify(obj));
                        };
                    }
                    if (!Object.hasOwn) {
                        Object.hasOwn = function(obj, prop) {
                            return Object.prototype.hasOwnProperty.call(obj, prop);
                        };
                    }
                    if (typeof Array.prototype.at === 'undefined') {
                        Array.prototype.at = function(n) {
                            n = Math.trunc(n) || 0;
                            if (n < 0) n += this.length;
                            return this[n];
                        };
                    }
                    if (typeof String.prototype.at === 'undefined') {
                        String.prototype.at = function(n) {
                            n = Math.trunc(n) || 0;
                            if (n < 0) n += this.length;
                            return this[n];
                        };
                    }
                    if (typeof String.prototype.replaceAll === 'undefined') {
                        String.prototype.replaceAll = function(search, replacement) {
                            return this.split(search).join(replacement);
                        };
                    }
                </script>
                <script src="mermaid/mermaid.min.js"></script>
                <script>
                    $panZoomScript
                    var diagramCode = `$escapedCode`;
                    var settings = {
                        startOnLoad: false,
                        theme: '$theme',
                        securityLevel: 'loose',
                        flowchart: { htmlLabels: $htmlLabels }
                    };
                    mermaid.initialize(settings);

                    (async function() {
                        try {
                            var result = await mermaid.render('mermaid-graph', diagramCode);
                            document.getElementById('mermaid-container').innerHTML = result.svg;
                            if (window.startPanZoom) startPanZoom();
                            try {
                                if (window.MermaidBridge && window.MermaidBridge.onSvg) {
                                    window.MermaidBridge.onSvg(result.svg);
                                }
                            } catch (e) { /* swallow; bridge failure must not break visible render */ }
                        } catch (e) {
                            document.getElementById('error-display').style.display = 'block';
                            document.getElementById('error-display').textContent = 'Mermaid parse error:\n' + e.message + '\n\nRaw code:\n' + diagramCode;
                        }
                    })();
                </script>
            </body>
            </html>
        """.trimIndent()
    }
}
