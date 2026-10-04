from __future__ import annotations
class ConnectorBus:
    def __init__(self):self.adapters={};self.schema_cache={}
    def register(self,name,adapter):self.adapters[name]=adapter
    def capabilities(self,name):return frozenset(self.adapters[name].capabilities())
    def call(self,name,verb,payload):
        a=self.adapters[name]
        if verb not in self.capabilities(name):raise NotImplementedError(verb)
        return a.call(verb,payload)
    def mcp_tools(self,name,version=''):
        key=(name,version)
        if key not in self.schema_cache:self.schema_cache[key]=tuple(self.call(name,'tools/list',{}))
        return self.schema_cache[key]
