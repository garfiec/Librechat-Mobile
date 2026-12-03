#!/usr/bin/env python3
"""Loopback proxy to the Anthropic Messages API that holds the API key.

  proxy.py PORT MODEL[,MODEL…]        (env: ANTHROPIC_API_KEY, optional ANTHROPIC_API_KEY_2, _3, …)

The agent runs as another user with ANTHROPIC_BASE_URL pointing here and no key of its own, so
nothing it runs can read or print the key. Only POST /v1/messages and its count_tokens are forwarded,
only for the listed models, and never with server-side tools, MCP servers or URL sources (the API
would fetch those).

Keys are tried in order. A key the API rejects as invalid or out of credit is dropped
for the rest of the run and the request is retried with the next one; the last key's answer is
always passed through.
"""
import http.client, json, os, re, sys, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

_NAMES = ["ANTHROPIC_API_KEY"] + sorted(
    (n for n in os.environ if re.fullmatch(r"ANTHROPIC_API_KEY_\d+", n)), key=lambda n: int(n.rsplit("_", 1)[1]))
KEYS = [k for k in (os.environ.pop(n, "").strip() for n in _NAMES) if k]
if not KEYS:
    sys.exit("no API key")
LIVE = [0]  # index of the first key not yet dropped
LOCK = threading.Lock()
UPSTREAM = "api.anthropic.com"
MODELS = set(sys.argv[2].split(","))
DROP = {"host", "x-api-key", "authorization", "connection", "content-length", "accept-encoding"}


def no_duplicates(pairs):
    keys = [k for k, _ in pairs]
    if len(keys) != len(set(keys)):
        raise ValueError("duplicate key")
    return dict(pairs)


def key_failed(status, body):
    """True if the API refused the key itself. Not 403: the agent's own headers (betas) can cause it."""
    if status in (401, 402):
        return True
    if status == 400:
        try:
            error = json.loads(body).get("error") or {}
        except (ValueError, AttributeError):
            return False
        return error.get("type") == "billing_error" or str(error.get("message")).startswith(
            "Your credit balance is too low")
    return False


def fetches_url(node):
    """True if any content block asks the API to fetch a URL (image/document sources)."""
    if isinstance(node, dict):
        source = node.get("source")
        if node.get("type") in ("image", "document") and not (
                isinstance(source, dict) and source.get("type") in ("base64", "text")):
            return True
        return any(fetches_url(v) for v in node.values())
    if isinstance(node, list):
        return any(fetches_url(v) for v in node)
    return False


class Proxy(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_POST(self):
        if self.path.split("?")[0] not in ("/v1/messages", "/v1/messages/count_tokens"):
            print(f"refused path {self.path[:80]!r}", file=sys.stderr, flush=True)
            self.send_error(403)
            return
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        try:
            req = json.loads(body, object_pairs_hook=no_duplicates)
        except ValueError:
            req = None
        if not isinstance(req, dict) or req.get("model") not in MODELS or "mcp_servers" in req or any(
                isinstance(t, dict) and "type" in t and not t["type"].startswith("custom")
                for t in req.get("tools") or []) or fetches_url(req.get("messages")) or fetches_url(req.get("system")):
            model = req.get("model") if isinstance(req, dict) else None
            print(f"refused body model={str(model)[:60]!r}", file=sys.stderr, flush=True)
            self.send_error(403)
            return
        headers = {k: v for k, v in self.headers.items() if k.lower() not in DROP}
        with LOCK:
            index = LIVE[0]
        while True:
            headers["x-api-key"] = KEYS[index]
            upstream = http.client.HTTPSConnection(UPSTREAM, timeout=600)
            upstream.request("POST", self.path, body=body, headers=headers)
            resp = upstream.getresponse()
            buffered = resp.read() if resp.status in (400, 401, 402) else None
            if index + 1 < len(KEYS) and key_failed(resp.status, buffered):
                upstream.close()
                with LOCK:
                    if LIVE[0] <= index:
                        LIVE[0] = index + 1
                        print(f"key {index + 1} refused ({resp.status}), switching to key {index + 2}",
                              file=sys.stderr, flush=True)
                    index = LIVE[0]
                continue
            break
        self.send_response(resp.status)
        for k, v in resp.getheaders():
            if k.lower() not in ("transfer-encoding", "connection", "content-length"):
                self.send_header(k, v)
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()
        while chunk := (buffered if buffered is not None else resp.read1(65536)):
            self.wfile.write(b"%x\r\n%s\r\n" % (len(chunk), chunk))
            self.wfile.flush()
            if buffered is not None:
                break
        self.wfile.write(b"0\r\n\r\n")
        upstream.close()

    def do_GET(self):
        self.send_error(403)

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Proxy).serve_forever()
