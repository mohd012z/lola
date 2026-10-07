"""H3: safe web/browser contracts; network/browser implementations are injected."""
from __future__ import annotations
from dataclasses import dataclass
from ipaddress import ip_address
from urllib.parse import urlparse
from typing import Protocol, Any
import socket

@dataclass(frozen=True)
class WebEvidence:
    url:str; title:str; text:str; status:int=200; content_type:str="text/plain"

class WebTransport(Protocol):
    def fetch(self,url:str,*,timeout:float,max_bytes:int)->WebEvidence: ...
    def search(self,query:str,*,limit:int)->list[WebEvidence]: ...

class WebGateway:
    def __init__(self,transport:WebTransport|None=None): self.transport=transport
    def validate(self,url:str)->str:
        u=urlparse(url)
        if u.scheme!="https" or not u.hostname: raise ValueError("HTTPS URL required")
        host=u.hostname.lower()
        if host in {"localhost","localhost.localdomain"}: raise PermissionError("local target blocked")
        try:
            for info in socket.getaddrinfo(host,None):
                a=ip_address(info[4][0])
                if a.is_private or a.is_loopback or a.is_link_local or a.is_multicast: raise PermissionError("private target blocked")
        except socket.gaierror: pass
        return url
    def fetch(self,url:str,grants:set[str],timeout:float=15,max_bytes:int=2_000_000)->WebEvidence:
        if "network.read" not in grants: raise PermissionError("network.read required")
        self.validate(url)
        if not self.transport: raise RuntimeError("web transport unavailable")
        return self.transport.fetch(url,timeout=timeout,max_bytes=max_bytes)
    def search(self,q:str,grants:set[str],limit:int=10)->list[WebEvidence]:
        if "network.read" not in grants: raise PermissionError("network.read required")
        if not self.transport: raise RuntimeError("search provider unavailable")
        return self.transport.search(q,limit=max(1,min(limit,25)))

class BrowserBackend(Protocol):
    def call(self,op:str,**kwargs:Any)->Any: ...

class BrowserTool:
    OPS={"navigate","snapshot","select","type","scroll","back","forward","close"}
    def __init__(self,backend:BrowserBackend|None=None): self.backend=backend
    def call(self,op:str,grants:set[str],**kwargs:Any)->Any:
        if op not in self.OPS: raise PermissionError("browser operation blocked")
        if "network.read" not in grants: raise PermissionError("network.read required")
        if not self.backend: raise RuntimeError("browser backend unavailable")
        return self.backend.call(op,**kwargs)
