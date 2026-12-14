#!/usr/bin/env python3
"""A tiny OpenAI Responses-compatible SSE server used only for the local demo."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

calls = 0

def completed(output, inp, out):
    return {
        "type": "response.completed",
        "response": {
            "id": "resp_demo", "status": "completed", "model": "fake-model",
            "output": output,
            "usage": {"input_tokens": inp, "output_tokens": out,
                      "input_tokens_details": {"cached_tokens": 0},
                      "output_tokens_details": {"reasoning_tokens": 0}},
        },
    }

class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def do_POST(self):
        global calls
        length = int(self.headers.get("content-length", 0))
        body = json.loads(self.rfile.read(length) or b"{}")
        calls += 1
        if calls == 1:
            args = json.dumps({"command": "printf 'hello from java bash\\n'",
                               "description": "Print a greeting from bash", "timeout_s": 10})
            output = [{"type": "function_call", "name": "bash", "arguments": args, "call_id": "call_1"}]
            payload = completed(output, 42, 6)
        else:
            output = [{"type": "message", "role": "assistant",
                       "content": [{"type": "output_text", "text": "Done. The command printed `hello from java bash`."}]}]
            payload = completed(output, 64, 12)
        data = ("data: " + json.dumps(payload) + "\n\n").encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def log_message(self, *args):
        pass

if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 18080), Handler).serve_forever()
