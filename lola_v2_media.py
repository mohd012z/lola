from __future__ import annotations
class AuraMediaRouter:
    def __init__(self,registry):self.registry=registry
    def execute(self,capability_id,payload,budget):
        if budget.decision.value in ('STOP','CHECKPOINT','QUEUE'):return None
        backend=self.registry.load(capability_id)
        return backend(payload,budget) if callable(backend) else backend.execute(payload,budget)
