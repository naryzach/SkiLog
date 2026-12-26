"""A small WebDAV server for the tests, with a certificate that nobody vouches for, like the one of a NAS at home.

    python3 webdav_server.py <folder> [port]

It listens on this computer only, for the user "test" with the password "test-only", prints its port and runs until it is
stopped. Like Nextcloud it takes no file that is called ".part". A folder called "read-only" refuses to be written to, one
called "no-move" can't rename files, and one called "no-hidden" takes no names that begin with a dot.
"""
import base64
import email.utils
import os
import shutil
import ssl
import subprocess
import sys
import tempfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import quote, unquote, urlparse

ROOT = os.path.abspath(sys.argv[1])
LOGIN = "Basic " + base64.b64encode(b"test:test-only").decode()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def path_of(self, address):
        full = os.path.normpath(os.path.join(ROOT, unquote(urlparse(address).path).lstrip("/")))
        return full if full == ROOT or full.startswith(ROOT + os.sep) else None

    def answer(self, status, body=b"", kind="text/plain"):
        self.send_response(status)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Content-Type", kind)
        self.end_headers()
        self.wfile.write(body)

    def handle_method(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if self.headers.get("Authorization") != LOGIN:
            self.send_response(401)
            self.send_header("WWW-Authenticate", 'Basic realm="test"')
            self.send_header("Content-Length", "0")
            return self.end_headers()
        path = self.path_of(self.path)
        if path is None:
            return self.answer(403)
        if self.command in ("PUT", "MKCOL", "DELETE", "MOVE") and "/read-only" in self.path:
            return self.answer(403)
        name = os.path.basename(path)
        if self.command == "PUT" and (name.endswith(".part") or ("/no-hidden/" in self.path and name.startswith("."))):
            return self.answer(403)
        getattr(self, "run_" + self.command.lower())(path, body)

    do_GET = do_PUT = do_DELETE = do_PROPFIND = do_MKCOL = do_MOVE = handle_method

    def run_get(self, path, _):
        if not os.path.isfile(path):
            return self.answer(404)
        with open(path, "rb") as file:
            self.answer(200, file.read(), "application/json")

    def run_put(self, path, body):
        if not os.path.isdir(os.path.dirname(path)):
            return self.answer(409)
        new = not os.path.exists(path)
        with open(path, "wb") as file:
            file.write(body)
        self.answer(201 if new else 204)

    def run_delete(self, path, _):
        if not os.path.exists(path):
            return self.answer(404)
        shutil.rmtree(path) if os.path.isdir(path) else os.remove(path)
        self.answer(204)

    def run_mkcol(self, path, _):
        if os.path.exists(path):
            return self.answer(405)
        if not os.path.isdir(os.path.dirname(path)):
            return self.answer(409)
        os.mkdir(path)
        self.answer(201)

    def run_move(self, path, _):
        target = self.path_of(self.headers.get("Destination", ""))
        if "/no-move/" in self.path:
            return self.answer(501)
        if target is None or not os.path.exists(path):
            return self.answer(404)
        os.replace(path, target)
        self.answer(201)

    def run_propfind(self, path, _):
        if not os.path.exists(path):
            return self.answer(404)
        found = [path]
        if os.path.isdir(path) and self.headers.get("Depth", "1") != "0":
            found += sorted(os.path.join(path, name) for name in os.listdir(path))
        rows = "".join(self.describe(one) for one in found)
        xml = '<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:">%s</D:multistatus>' % rows
        self.answer(207, xml.encode(), "application/xml; charset=utf-8")

    def describe(self, path):
        folder = os.path.isdir(path)
        inner = "/" + os.path.relpath(path, ROOT).replace(os.sep, "/")
        href = quote("/" if inner == "/." else inner + ("/" if folder else ""))
        about = "<D:resourcetype>%s</D:resourcetype>" % ("<D:collection/>" if folder else "")
        about += "<D:getlastmodified>%s</D:getlastmodified>" % email.utils.formatdate(os.path.getmtime(path), usegmt=True)
        if not folder:
            about += "<D:getcontentlength>%d</D:getcontentlength>" % os.path.getsize(path)
        return ("<D:response><D:href>%s</D:href><D:propstat><D:prop>%s</D:prop>"
                "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>") % (href, about)

    def log_message(self, format, *args):
        sys.stderr.write("webdav: %s %s\n" % (self.command, format % args))


def main():
    os.makedirs(ROOT, exist_ok=True)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    with tempfile.TemporaryDirectory() as folder:
        key, cert = os.path.join(folder, "key.pem"), os.path.join(folder, "cert.pem")
        subprocess.run(
            ["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", key, "-out", cert, "-days", "2", "-subj", "/CN=localhost"],
            check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        context.load_cert_chain(cert, key)
    server = ThreadingHTTPServer(("127.0.0.1", int(sys.argv[2]) if len(sys.argv) > 2 else 0), Handler)
    server.daemon_threads = True
    # The handshake belongs to the connection's own thread: one that never finishes must not stop the others.
    server.socket = context.wrap_socket(server.socket, server_side=True, do_handshake_on_connect=False)
    print(server.server_port, flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
