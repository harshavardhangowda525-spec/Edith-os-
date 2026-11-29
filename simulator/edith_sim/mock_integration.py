"""Mock Infinity Lead OS / CRM / ORBIT endpoint for testing the app's Business integrations.

  python3 -m edith_sim.mock_integration --port 8090 --key devkey
Then in the app: Settings > Business integrations > Base URL http://<laptop-ip>:8090, API key devkey.

All data returned is SAMPLE data and is labelled as such in every record.
"""
import argparse
import json
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def summary(now_ms: int) -> dict:
    h = 3600_000
    return {
        "followUps": [{"client": "SAMPLE Clinic", "action": "Proposal revision", "dueAt": now_ms - h, "urgent": True},
                      {"client": "SAMPLE Bakery", "action": "Quote reply", "dueAt": now_ms + 3 * h}],
        "enquiries": [{"name": "SAMPLE Lead", "summary": "Website for a dental clinic", "receivedAt": now_ms - 2 * h, "source": "mock"}],
        "proposals": [{"client": "SAMPLE Clinic", "title": "Website + booking", "status": "Sent"}],
        "tasks": [{"client": "SAMPLE Bakery", "title": "Upload menu photos", "dueAt": now_ms + 24 * h}],
        "meetings": [{"title": "SAMPLE demo", "startAt": now_ms + 2 * h, "endAt": now_ms + int(2.5 * h), "isMeet": True}],
        "priorities": ["SAMPLE: send revised proposal"],
    }


def make_handler(key):
    class H(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path.rstrip("/") != "/edith/v1/summary":
                self.send_error(404)
                return
            if key and self.headers.get("Authorization") != f"Bearer {key}":
                self.send_error(401)
                return
            body = json.dumps(summary(int(time.time() * 1000))).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
    return H


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8090)
    ap.add_argument("--key", default="devkey")
    ap.add_argument("--bind", default="0.0.0.0")
    a = ap.parse_args()
    print(f"mock integration on http://{a.bind}:{a.port}/edith/v1/summary (sample data)")
    ThreadingHTTPServer((a.bind, a.port), make_handler(a.key)).serve_forever()


if __name__ == "__main__":
    main()
