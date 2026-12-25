"""Local deterministic Chat Completions fixture for the Kafka offsets exercise."""
import json
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


def reply(operation, data):
    if operation == "prepare":
        time.sleep(3)
        if "position of a record in a partition" not in data["content"]:
            return json.dumps({"sufficient": False, "reason": "Для демо используйте пример Kafka offsets из USE_CASES.md"})
    if operation == "analyze":
        operation = "analyze-second" if "position of a record in a partition" in data["answer"]["text"] else "analyze-first"
    if operation not in {"prepare", "analyze-first", "analyze-second", "question", "grade"}:
        raise ValueError("Unsupported operation")
    raw = Path("/fixtures", operation + ".response.json").read_text()
    if "{{knowledgeId}}" in raw:
        raw = raw.replace("{{knowledgeId}}", data["aspects"][0]["knowledgeItems"][0]["id"])
    if operation == "grade":
        raw = raw.replace("{{answerId}}", data["evidenceAnswers"][-1]["id"])
    return raw


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            request = json.loads(payload["messages"][1]["content"])
            text = reply(request["operation"], request["input"])
            response = json.dumps({"choices": [{"message": {"content": text}}]}).encode()
        except (ValueError, KeyError, IndexError):
            self.send_error(400)
            return
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(response)))
        self.end_headers()
        self.wfile.write(response)


ThreadingHTTPServer(("127.0.0.1", 8099), Handler).serve_forever()
