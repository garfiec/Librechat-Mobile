package com.garfiec.librechat.feature.chat.components.artifact

const val MAX_ARTIFACT_DOWNLOAD_BYTES = 20 * 1024 * 1024

/** The part of a `data:` address before its comma may be this long. */
const val MAX_DATA_HEADER_CHARS = 256

/** The longest `data:` address that can hold [maxBytes]: base64 takes 4 characters for 3 bytes, `%XX` 3 for one. */
fun maxDataAddressChars(base64: Boolean, maxBytes: Int = MAX_ARTIFACT_DOWNLOAD_BYTES): Long =
    MAX_DATA_HEADER_CHARS + if (base64) (maxBytes + 2L) / 3 * 4 else maxBytes * 3L

const val ARTIFACT_DOWNLOAD_ANDROID_BRIDGE = "ArtifactDownloadBridge"

const val ARTIFACT_DOWNLOAD_IOS_HANDLER = "artifactDownload"

/**
 * Hands the file behind a clicked `<a download>` to the app as a name and a `data:` address; an
 * empty address is a file that is too big or couldn't be read.
 *
 * Blobs are kept as the page makes them, as its policy won't let it fetch a `blob:` address, and for a
 * moment past `revokeObjectURL`, which pages call right after the click. A link the page clicks itself
 * is often outside the document, where no listener sees it, hence the two overrides.
 *
 * SECURITY: runs in the page's own world, so the app trusts nothing it sends. See `ArtifactDownloads`.
 */
internal val ARTIFACT_DOWNLOAD_SCRIPT = """
    (() => {
      const ios = window.webkit && window.webkit.messageHandlers &&
        window.webkit.messageHandlers.$ARTIFACT_DOWNLOAD_IOS_HANDLER;
      const android = window.$ARTIFACT_DOWNLOAD_ANDROID_BRIDGE;
      if (!ios && !android) return;
      const send = (name, data) => (ios ? ios.postMessage([name, data]) : android.save(name, data));
      const blobs = new Map();
      const create = URL.createObjectURL;
      URL.createObjectURL = function (source) {
        const url = create.apply(URL, arguments);
        if (source instanceof Blob) blobs.set(url, source);
        return url;
      };
      const revoke = URL.revokeObjectURL;
      URL.revokeObjectURL = function (url) {
        setTimeout(() => blobs.delete(String(url)), 1000);
        return revoke.apply(URL, arguments);
      };
      const take = (link) => {
        if (!link.hasAttribute('download')) return;
        const name = link.download;
        const url = link.href;
        if (/^data:/i.test(url)) {
          const max = /^data:[^,]*;base64 *,/i.test(url)
            ? ${maxDataAddressChars(base64 = true)} : ${maxDataAddressChars(base64 = false)};
          send(name, url.length > max ? '' : url);
        } else if (/^blob:/i.test(url)) {
          const blob = blobs.get(url);
          if (!blob || blob.size > $MAX_ARTIFACT_DOWNLOAD_BYTES) return send(name, '');
          const reader = new FileReader();
          reader.onload = () => send(name, reader.result);
          reader.onerror = () => send(name, '');
          reader.readAsDataURL(blob);
        }
      };
      window.addEventListener('click', (event) => {
        const link = event.isTrusted && event.composedPath().find((node) => node instanceof HTMLAnchorElement);
        if (link) setTimeout(() => event.defaultPrevented || take(link), 0);
      }, true);
      const links = HTMLAnchorElement.prototype;
      const click = links.click;
      links.click = function () {
        let seen;
        this.addEventListener('click', (event) => { seen = event; }, { capture: true, once: true });
        click.call(this);
        if (seen && !seen.defaultPrevented) take(this);
      };
      const dispatch = links.dispatchEvent;
      links.dispatchEvent = function (event) {
        const allowed = dispatch.call(this, event);
        if (allowed && event.type === 'click') take(this);
        return allowed;
      };
    })();
""".trimIndent()
