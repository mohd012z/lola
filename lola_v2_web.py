from __future__ import annotations
import ipaddress,socket,urllib.parse
class UnsafeTarget(ValueError):pass
class WebGateway:
    def __init__(self,resolver=None,transport=None,max_redirects=5,max_bytes=2_000_000): self.resolver=resolver or socket.getaddrinfo; self.transport=transport; self.max_redirects=max_redirects; self.max_bytes=max_bytes
    def _validated(self,url):
        u=urllib.parse.urlsplit(url)
        if u.scheme!='https' or not u.hostname: raise UnsafeTarget('https hostname required')
        try: infos=self.resolver(u.hostname,u.port or 443,type=socket.SOCK_STREAM)
        except OSError as e: raise UnsafeTarget('dns failed') from e
        ips=[]
        for x in infos:
            ip=ipaddress.ip_address(x[4][0]);
            if ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_reserved or ip.is_unspecified or ip.is_multicast: raise UnsafeTarget(str(ip))
            ips.append(str(ip))
        if not ips: raise UnsafeTarget('no address')
        return u,tuple(ips)
    def fetch(self,url,budget=None):
        if self.transport is None: raise RuntimeError('transport missing')
        current=url
        for _ in range(self.max_redirects+1):
            _,ips=self._validated(current); r=self.transport(current,ips,self.max_bytes,budget)
            if getattr(r,'redirect',None): current=r.redirect; continue
            body=getattr(r,'body',b'')
            if len(body)>self.max_bytes: raise ValueError('response too large')
            return r
        raise ValueError('too many redirects')
