from __future__ import annotations
class DeviceBridge:
    OBSERVE=frozenset({'snapshot','read','focus_info'}); ACT=frozenset({'open','focus','select','scroll','type','back'}); HIGH=frozenset({'send','publish','delete','install','purchase','system_change'})
    def __init__(self,adapter):self.adapter=adapter
    def execute(self,op,payload,permissions,approved=False):
        if op in self.OBSERVE: required='device.observe'
        elif op in self.ACT: required='device.act'
        elif op in self.HIGH: required='device.high_impact'
        else:raise ValueError(op)
        if required not in permissions:raise PermissionError(required)
        if op in self.HIGH and not approved:raise PermissionError('explicit approval required')
        return self.adapter.execute(op,payload)
DesktopBridge=DeviceBridge
