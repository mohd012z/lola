"""LOLA CPU staging inference. No paid API, no uploads, no conversation persistence."""
import gc, json, os, re, threading, time, uuid
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MODELS = json.loads(Path(__file__).with_name("models.json").read_text())
LOCK = threading.Lock()
ACTIVE = None
ENGINE = None
SMOKE = {}
MAX_BODY = 65536

def role_for(model, messages):
    if model in MODELS:
        return model
    if model not in ("auto","lola-auto",None):
        raise ValueError("unknown model")
    text = next((m["content"] for m in reversed(messages) if m["role"] == "user"), "")
    return "code" if re.search(r"\b(code|coding|python|kotlin|debug|function|java|javascript|source code|compile)\b", text, re.I) else "chat"

def validate(data):
    if not isinstance(data,dict) or type(data.get("stream",False)) is not bool:
        raise ValueError("stream must be a boolean")
    if data.get("tools") or data.get("functions"):
        raise ValueError("tool execution is not supported")
    messages=data.get("messages")
    if not isinstance(messages,list) or not 1<=len(messages)<=24:
        raise ValueError("messages must contain 1-24 entries")
    if any(not isinstance(m,dict) or m.get("role") not in ("system","user","assistant") or not isinstance(m.get("content"),str) for m in messages):
        raise ValueError("only text chat messages are supported")
    if sum(len(m["content"]) for m in messages)>6000:
        raise ValueError("context too large; maximum 6000 characters")
    n=data.get("max_tokens",256)
    if type(n) is not int or not 1<=n<=512:
        raise ValueError("max_tokens must be 1-512")
    temperature=data.get("temperature",0.3)
    if type(temperature) not in (int,float) or not 0<=temperature<=1:
        raise ValueError("temperature must be 0-1")
    return role_for(data.get("model","auto"),messages), messages,n

def load_model(role):
    global ACTIVE, ENGINE
    if role==ACTIVE and ENGINE is not None:
        return ENGINE
    if ENGINE is not None:
        ENGINE.close()
        ENGINE=None
        ACTIVE=None
        gc.collect()
    from huggingface_hub import hf_hub_download
    from llama_cpp import Llama
    spec=MODELS[role]
    path=hf_hub_download(repo_id=spec["repo"],filename=spec["file"],revision=spec["revision"],token=False)
    if os.path.getsize(path)!=spec["size"]:
        raise RuntimeError("model size mismatch")
    with open(path,"rb") as f:
        if f.read(4)!=b"GGUF":
            raise RuntimeError("invalid GGUF")
    ENGINE=Llama(model_path=path,n_ctx=4096,n_threads=2,n_batch=128,n_gpu_layers=0,chat_format="chatml",verbose=False)
    ACTIVE=role
    return ENGINE

def infer(data):
    role,messages,n=validate(data)
    if data.get("stream",False):
        raise ValueError("use stream handler")
    if not LOCK.acquire(blocking=False):
        raise BlockingIOError("model busy; retry later")
    try:
        engine=load_model(role)
        result=engine.create_chat_completion(messages=messages,max_tokens=n,temperature=data.get("temperature",0.3),stream=False)
        result["model"]=role
        return result
    finally:
        LOCK.release()

def write_sse(write, chunks, role):
    finished=False
    for chunk in chunks:
        chunk["model"]=role
        write(("data: "+json.dumps(chunk,ensure_ascii=False)+"\n\n").encode("utf-8"))
        if any(isinstance(c.get("finish_reason"),str) for c in chunk.get("choices",[])):
            finished=True
    if not finished:
        raise RuntimeError("stream did not finish")
    write(b"data: [DONE]\n\n")

def smoke():
    if not LOCK.acquire(blocking=False):
        raise BlockingIOError("model busy; retry later")
    try:
        for role,prompt in [("chat","Reply with exactly LOLA_READY"),("code","Return only Python code: def add(a,b): return a+b")]:
            start=time.monotonic()
            try:
                result=load_model(role).create_chat_completion(messages=[{"role":"user","content":prompt}],max_tokens=64,temperature=0,stream=False)
                answer=result["choices"][0]["message"]["content"] or ""
                SMOKE[role]={"generated":bool(answer.strip()),"expected_content":("LOLA_READY" in answer if role=="chat" else "def add" in answer and "a+b" in answer.replace(" ","")),"seconds":round(time.monotonic()-start,2),"completion_tokens":result.get("usage",{}).get("completion_tokens")}
            except Exception as e:
                SMOKE[role]={"generated":False,"error":type(e).__name__}
        return dict(SMOKE)
    finally:
        LOCK.release()

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass
    def reply(self,status,data):
        body=json.dumps(data,ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type","application/json; charset=utf-8")
        self.send_header("Cache-Control","no-store")
        self.send_header("Content-Length",str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_GET(self):
        if self.path=="/":
            body=Path(__file__).with_name("index.html").read_bytes()
            self.send_response(200)
            self.send_header("Content-Type","text/html; charset=utf-8")
            self.send_header("Cache-Control","no-store")
            self.send_header("Content-Length",str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path=="/health":
            self.reply(200,{"service":"lola-cpu-staging","active_model":ACTIVE,"model_loaded":ENGINE is not None,"busy":LOCK.locked(),"smoke":dict(SMOKE),"private_work_upload":False,"paid_api":False})
        elif self.path=="/v1/models":
            self.reply(200,{"object":"list","data":[{"id":r,"object":"model","owned_by":"Qwen"} for r in ("auto","chat","code")]})
        else:
            self.reply(404,{"error":"not found"})
    def stream_chat(self,data):
        role,messages,n=validate(data)
        if not LOCK.acquire(blocking=False):
            raise BlockingIOError("model busy; retry later")
        started=False
        chunks=None
        try:
            engine=load_model(role)
            chunks=engine.create_chat_completion(messages=messages,max_tokens=n,temperature=data.get("temperature",0.3),stream=True)
            self.send_response(200)
            self.send_header("Content-Type","text/event-stream; charset=utf-8")
            self.send_header("Cache-Control","no-store")
            self.send_header("Connection","close")
            self.send_header("X-Accel-Buffering","no")
            self.end_headers()
            self.close_connection=True
            started=True
            def write(frame):
                self.wfile.write(frame)
                self.wfile.flush()
            write_sse(write,chunks,role)
        except (BrokenPipeError,ConnectionResetError):
            self.close_connection=True
        except Exception:
            if not started:
                raise
            try:
                self.wfile.write(b'data: {"error":{"message":"inference stream interrupted"}}\n\n')
                self.wfile.flush()
            except OSError:
                pass
        finally:
            try:
                if chunks is not None and hasattr(chunks,"close"):
                    chunks.close()
            finally:
                LOCK.release()

    def do_POST(self):
        try:
            if self.path not in ("/v1/chat/completions","/smoke"):
                return self.reply(404,{"error":"not found"})
            length=int(self.headers.get("Content-Length","0"))
            if not 0<length<=MAX_BODY:
                return self.reply(413,{"error":"invalid body size"})
            data=json.loads(self.rfile.read(length))
            if self.path=="/smoke":
                if data!={"run":True}:
                    raise ValueError("send {run:true}")
                return self.reply(200,smoke())
            if isinstance(data,dict) and data.get("stream") is True:
                return self.stream_chat(data)
            self.reply(200,infer(data))
        except ValueError as e:
            self.reply(400,{"error":{"message":str(e)}})
        except BlockingIOError:
            self.reply(503,{"error":{"message":"model busy; retry later"}})
        except Exception as e:
            self.reply(503,{"error":{"message":"inference failed: "+type(e).__name__}})
if __name__=="__main__":
    ThreadingHTTPServer(("0.0.0.0",7860),Handler).serve_forever()
