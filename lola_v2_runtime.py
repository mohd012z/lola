from __future__ import annotations
from lola_v2_store import V2Store
from lola_v2_capabilities import CapabilityRegistry
from lola_v2_resource_governor import ResourceGovernor
from lola_v2_router import CapabilityRouter,CognitiveRouter
from lola_v2_session import SessionStore
from lola_v2_memory import MemoryStore
from lola_v2_artifacts import ArtifactStore
class UnifiedRuntime:
    def __init__(self,path):
        self.store=V2Store(path);self.capabilities=CapabilityRegistry();self.resources=ResourceGovernor();self.router=CapabilityRouter(self.capabilities,self.resources);self.cognitive=CognitiveRouter();self.sessions=SessionStore(self.store);self.memory=MemoryStore(self.store);self.artifacts=ArtifactStore(self.store)
    def close(self):self.store.close()
