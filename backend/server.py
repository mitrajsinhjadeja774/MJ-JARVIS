"""Run behind a trusted HTTPS reverse proxy; configure secrets in environment."""
import os, json, hmac, urllib.request, urllib.error
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN = os.environ["JARVIS_CLIENT_TOKEN"]
UPSTREAM = os.environ["JARVIS_UPSTREAM_URL"]
KEY = os.environ["JARVIS_UPSTREAM_KEY"]
MODEL = os.environ["JARVIS_MODEL"]
if len(TOKEN) < 32 or not UPSTREAM.startswith("https://"):
    raise RuntimeError("Strong client token and HTTPS upstream required")

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass
    def send_json(self, status, data):
        body = json.dumps(data, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_POST(self):
        if self.path != "/ask":
            return self.send_json(404, {"error":"not found"})
        if not hmac.compare_digest(self.headers.get("Authorization","").encode(), ("Bearer "+TOKEN).encode()):
            return self.send_json(401, {"error":"unauthorized"})
        try:
            size = int(self.headers.get("Content-Length","0"))
            if not 0 < size <= 32768:
                return self.send_json(413, {"error":"invalid size"})
            data = json.loads(self.rfile.read(size))
            messages = data["messages"]
            if not isinstance(messages,list) or not 1 <= len(messages) <= 9:
                raise ValueError()
            for i,m in enumerate(messages):
                if m["role"] != ("user" if i%2==0 else "assistant") or not isinstance(m["content"],str) or not 0<len(m["content"])<=1500:
                    raise ValueError()
            if messages[-1]["role"]!="user":
                raise ValueError()
            lang = {"gu-IN":"Gujarati","hi-IN":"Hindi","en-IN":"English"}.get(data.get("language"),"Gujarati")
        except (ValueError,KeyError,TypeError):
            return self.send_json(400, {"error":"invalid request"})
        payload = {"model":MODEL,"messages":[{"role":"system","content":"You are JARVIS. Answer briefly in "+lang+". Provide text only; never claim to control the phone."}]+messages,"max_tokens":400}
        try:
            req=urllib.request.Request(UPSTREAM,data=json.dumps(payload).encode(),headers={"Authorization":"Bearer "+KEY,"Content-Type":"application/json"})
            with urllib.request.build_opener(NoRedirect()).open(req,timeout=10) as response:
                result=json.loads(response.read(65536))
            answer=result["choices"][0]["message"]["content"]
            if not isinstance(answer,str) or not answer.strip():
                raise ValueError()
            return self.send_json(200,{"answer":answer[:1200]})
        except Exception:
            return self.send_json(502,{"error":"AI unavailable"})

if __name__=="__main__":
    ThreadingHTTPServer(("127.0.0.1",8080),Handler).serve_forever()
