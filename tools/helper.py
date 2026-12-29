"""Answers in Google's place, and the PC's, for the test phone. Nothing here is real."""
import json, re, threading, urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOG, MODE = [], {"gem": "ok", "pc": "ok"}
RECIPE = {"name": "Test pasta", "ing": [{"a": "2 cups", "n": "pasta", "line": 0}, {"a": "Not Said", "n": "cream", "line": 0}],
          "sea": [{"a": "1 teaspoon", "n": "paprika", "line": 0}], "tools": [], "steps": [{"x": "Cook the pasta for {{[2 or 12 minutes?]}}.", "line": 0}], "notes": [],
          "qs": [{"r": "time", "q": "Was it 2 or 12 minutes?", "br": "[2 or 12 minutes?]", "o": ["2 minutes", "12 minutes"], "line": 0}], "tags": ["Pasta"]}
IDEAS = {"ideas": [{"name": "Test noodles %d" % i, "idea": "A plain test sentence.", "cuisine": "Korean", "effort": "Low", "foods": ["tofu", "noodles"]} for i in range(1, 6)]}

# a very small Google Drive: id -> [name, parent, bytes, trashed]
DRIVE, SESSION, CUT, SENT = {}, {}, [], []

class H(BaseHTTPRequestHandler):
    def drive(self, body=b""):
        u = urllib.parse.urlparse(self.path); q = dict(urllib.parse.parse_qsl(u.query)); one = u.path.split("/files/")[-1] if "/files/" in u.path else None
        how = self.headers.get("X-HTTP-Method-Override") or self.command
        if self.headers.get("Authorization") != "Bearer TEST-token":
            return self.out(401, {})
        def new(name, parent, b):
            i = "id%d" % (len(DRIVE) + 1); SENT.append(i); DRIVE[i] = [name, parent, b, False]; return self.out(200, {"id": i})
        if u.path.startswith("/session/"):
            s = SESSION[u.path]; m = re.match(r"bytes (?:(\d+)-(\d+)|\*)/(\d+)", self.headers["Content-Range"]); size = int(m[3])
            if m[1]:
                assert int(m[1]) == len(s[2]), "it should carry on from the right place"
                if not CUT: # the first upload is cut in half, to see that it carries on
                    CUT.append(1); body = body[:len(body) // 2]
                s[2] += body
            if len(s[2]) == size:
                return new(*s)
            self.send_response(308)
            if s[2]: self.send_header("Range", "bytes=0-%d" % (len(s[2]) - 1))
            self.send_header("Content-Length", "0"); self.end_headers(); return
        if u.path.endswith("/about"):
            return self.out(200, {"user": {"emailAddress": "name@mail.test"}})
        if u.path.startswith("/upload/"):
            if how == "PATCH":
                SENT.append(one); DRIVE[one][2] = body; DRIVE[one] = DRIVE.pop(one); return self.out(200, {"id": one})
            if q["uploadType"] == "resumable":
                j = json.loads(body); k = "/session/%d" % len(SESSION); SESSION[k] = [j["name"], j["parents"][0], b""]
                self.send_response(200); self.send_header("Location", "http://%s%s" % (self.headers["Host"], k)); self.send_header("Content-Length", "0"); self.end_headers(); return
            line = self.headers["Content-Type"].split("boundary=")[1].encode(); a = body.split(b"--" + line); j = json.loads(a[1].split(b"\r\n\r\n", 1)[1])
            return new(j["name"], j["parents"][0], a[2].split(b"\r\n\r\n", 1)[1][:-2])
        if how == "PATCH":
            DRIVE[one][3] = json.loads(body)["trashed"]; return self.out(200, {})
        if how == "POST":
            return new(json.loads(body)["name"], "", b"")
        if one:
            b = DRIVE[one][2]; self.send_response(200); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b); return
        m = re.match(r"'(\w+)' in parents", q["q"]) ; n = re.match(r"name='([^']+)'", q["q"])
        return self.out(200, {"files": [{"id": i, "name": f[0]} for i, f in DRIVE.items() if not f[3] and (f[1] == m[1] if m else f[0] == n[1])]})

    def log_message(self, *a):
        pass
    def out(self, code, o):
        b = json.dumps(o).encode()
        self.send_response(code); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_PUT(self):
        self.drive(self.rfile.read(int(self.headers["Content-Length"])))
    def do_GET(self):
        if self.path.startswith("/drive/"):
            return self.drive()
        LOG.append((self.path, dict(self.headers), b""))
        if self.path.startswith("/api/"):
            return self.out(200, {"data": [{"id": "gemma26b"}]})
        self.out(200 if self.headers.get("x-goog-api-key") == "TEST-google-key" else 400, {"name": "x", "error": {"message": "API_KEY_INVALID"}})
    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        if self.path.startswith(("/drive/", "/upload/")):
            return self.drive(body)
        LOG.append((self.path, dict(self.headers), body))
        if self.path.endswith("/transcriptions"):
            return self.out(200, {"text": "two cups"})
        j = json.loads(body)
        if self.path == "/api/chat/completions":
            t = j["messages"][0]["content"]
            return self.out(200, {"choices": [{"message": {"content": "```json\n" + json.dumps(IDEAS if "food ideas" in t else RECIPE) + "\n```"}}]})
        if MODE["gem"] == "limit":
            return self.out(429, {"error": {"details": [{"quotaId": "GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]}})
        parts = j["contents"][0]["parts"]
        a = {"heard": "two cups", "answer": "2 cups"} if len(parts) > 1 else IDEAS if "food ideas" in parts[0]["text"] else RECIPE
        self.out(200, {"candidates": [{"content": {"parts": [{"text": json.dumps(a)}]}}]})

def start(port=8765):
    threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", port), H).serve_forever, daemon=True).start()
