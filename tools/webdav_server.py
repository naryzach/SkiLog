"""A tiny WebDAV server for testing SkiLog's NAS backup. Basic auth ski / pw123, root = ./dav_root, http://0.0.0.0:8081/
(the Android emulator reaches the host at 10.0.2.2)."""
import base64
import os
import shutil
import sys
from email.utils import formatdate
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, quote

ROOT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else "dav_root")
USER, PASSWORD = "ski", "pw123"
os.makedirs(ROOT, exist_ok=True)


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.command, self.path))

    def _auth(self):
        header = self.headers.get("Authorization", "")
        if header.startswith("Basic "):
            try:
                user, _, pw = base64.b64decode(header[6:]).decode().partition(":")
                if user == USER and pw == PASSWORD:
                    return True
            except Exception:
                pass
        self.send_response(401)
        self.send_header("WWW-Authenticate", 'Basic realm="skilog"')
        self.send_header("Content-Length", "0")
        self.end_headers()
        return False

    def _path(self):
        rel = unquote(self.path.split("?")[0]).lstrip("/")
        full = os.path.abspath(os.path.join(ROOT, rel))
        if not full.startswith(ROOT):
            return None
        return full

    def _reply(self, code, body=b"", ctype="text/plain"):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        if body:
            self.send_header("Content-Type", ctype)
        self.end_headers()
        if body:
            self.wfile.write(body)

    def _body(self):
        n = int(self.headers.get("Content-Length", "0") or 0)
        return self.rfile.read(n) if n else b""

    def do_PROPFIND(self):
        if not self._auth():
            return
        self._body()
        p = self._path()
        if p is None or not os.path.exists(p):
            return self._reply(404)
        items = [(p, self.path)]
        if os.path.isdir(p) and self.headers.get("Depth", "1") != "0":
            base = self.path if self.path.endswith("/") else self.path + "/"
            for name in sorted(os.listdir(p)):
                items.append((os.path.join(p, name), base + quote(name)))
        parts = ['<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">']
        for full, href in items:
            st = os.stat(full)
            if os.path.isdir(full):
                props = "<d:resourcetype><d:collection/></d:resourcetype>"
            else:
                props = "<d:resourcetype/><d:getcontentlength>%d</d:getcontentlength>" % st.st_size
            props += "<d:getlastmodified>%s</d:getlastmodified>" % formatdate(st.st_mtime, usegmt=True)
            parts.append("<d:response><d:href>%s</d:href><d:propstat><d:prop>%s</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" % (href, props))
        parts.append("</d:multistatus>")
        self._reply(207, "".join(parts).encode(), "application/xml")

    def do_MKCOL(self):
        if not self._auth():
            return
        p = self._path()
        if p is None:
            return self._reply(403)
        if os.path.exists(p):
            return self._reply(405)
        try:
            os.mkdir(p)
        except OSError:
            return self._reply(409)
        self._reply(201)

    def do_PUT(self):
        if not self._auth():
            return
        data = self._body()
        p = self._path()
        if p is None or not os.path.isdir(os.path.dirname(p)):
            return self._reply(409)
        existed = os.path.exists(p)
        with open(p, "wb") as f:
            f.write(data)
        self._reply(204 if existed else 201)

    def do_GET(self):
        if not self._auth():
            return
        p = self._path()
        if p is None or not os.path.isfile(p):
            return self._reply(404)
        with open(p, "rb") as f:
            self._reply(200, f.read(), "application/octet-stream")

    def do_DELETE(self):
        if not self._auth():
            return
        p = self._path()
        if p is None or not os.path.exists(p):
            return self._reply(404)
        if os.path.isdir(p):
            shutil.rmtree(p)
        else:
            os.remove(p)
        self._reply(204)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8081), H).serve_forever()
