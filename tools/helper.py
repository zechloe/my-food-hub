"""Answers in Google's place, and the PC's, for the test phone. Nothing here is real."""
import json, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOG, MODE = [], {"gem": "ok", "pc": "ok"}
RECIPE = {"name": "Test pasta", "ing": [{"a": "2 cups", "n": "pasta", "line": 0}, {"a": "Not Said", "n": "cream", "line": 0}],
          "sea": [{"a": "1 teaspoon", "n": "paprika", "line": 0}], "tools": [], "steps": [{"x": "Cook the pasta for {{[2 or 12 minutes?]}}.", "line": 0}], "notes": [],
          "qs": [{"r": "time", "q": "Was it 2 or 12 minutes?", "br": "[2 or 12 minutes?]", "o": ["2 minutes", "12 minutes"], "line": 0}], "tags": ["Pasta"]}
IDEAS = {"ideas": [{"name": "Test noodles %d" % i, "idea": "A plain test sentence.", "cuisine": "Korean", "effort": "Low", "foods": ["tofu", "noodles"]} for i in range(1, 6)]}

class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass
    def out(self, code, o):
        b = json.dumps(o).encode()
        self.send_response(code); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        LOG.append((self.path, dict(self.headers), b""))
        if self.path.startswith("/api/"):
            return self.out(200, {"data": [{"id": "gemma26b"}]})
        self.out(200 if self.headers.get("x-goog-api-key") == "TEST-google-key" else 400, {"name": "x", "error": {"message": "API_KEY_INVALID"}})
    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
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
