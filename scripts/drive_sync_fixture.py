"""Local-only Drive v3 subset for running the two app adapters against one synthetic account."""
from email import policy
from email.parser import BytesParser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
from urllib.parse import urlparse, parse_qs

files = {}
lock = threading.Lock()

class Handler(BaseHTTPRequestHandler):
    def auth(self):
        if self.headers.get("Authorization") == "Bearer fixture":
            return True
        self.send_error(401)
        return False

    def reply(self, body, mime="application/json"):
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if not self.auth():
            return
        parsed = urlparse(self.path)
        if parsed.path == "/drive/v3/files":
            query = parse_qs(parsed.query)
            if query.get("spaces") != ["appDataFolder"] or "appProperties" not in query.get("q", [""])[0]:
                return self.send_error(400)
            start = int(query.get("pageToken", ["0"])[0])
            with lock:
                ordered = list(files.items())
            # Exercise pagination on small fixtures.
            out = {"files": [{"id": k, "name": v[0]} for k,v in ordered[start:start+2]]}
            if start + 2 < len(ordered):
                out["nextPageToken"] = str(start + 2)
            self.reply(json.dumps(out).encode())
        else:
            key = parsed.path.removeprefix("/drive/v3/files/")
            if key not in files or parsed.query != "alt=media":
                return self.send_error(404)
            self.reply(files[key][1], "application/octet-stream")

    def do_POST(self):
        if not self.auth():
            return
        if urlparse(self.path).path != "/upload/drive/v3/files":
            return self.send_error(404)
        raw = self.rfile.read(int(self.headers["Content-Length"]))
        doc = BytesParser(policy=policy.default).parsebytes(
            ("Content-Type: " + self.headers["Content-Type"] + "\r\n\r\n").encode() + raw)
        meta, blob = doc.get_payload()
        info = json.loads(meta.get_payload(decode=True))
        if info["parents"] != ["appDataFolder"] or info["appProperties"] != {"alterSync":"1"}:
            return self.send_error(400)
        with lock:
            key = str(len(files) + 1)
            files[key] = (info["name"], blob.get_payload(decode=True))
        self.reply(json.dumps({"id":key}).encode())

    def log_message(self, *args):
        pass

if __name__ == "__main__":
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    print("http://127.0.0.1:" + str(server.server_port), flush=True)
    server.serve_forever()
