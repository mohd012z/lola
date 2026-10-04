"""H10: messaging/integration facade over ConnectorBus."""
from __future__ import annotations
from typing import Any
from lola_hermes_scheduler_connectors import ConnectorBus

class IntegrationService:
    def __init__(self,bus:ConnectorBus): self.bus=bus
    def send_message(self,connector_id:str,target:str,text:str,grants:set[str])->Any:
        if "message.send" not in grants: raise PermissionError("message.send required")
        return self.bus.call(connector_id,"send",{"target":target,"text":text},grants|{"connector.use"})
    def query(self,connector_id:str,verb:str,payload:dict[str,Any],grants:set[str])->Any:
        return self.bus.call(connector_id,verb,payload,grants)
