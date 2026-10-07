"""Composition root for LOLA Hermes-class mobile capabilities.
No backend is trusted implicitly; external/device/execution providers are injected.
"""
from __future__ import annotations
from dataclasses import dataclass
from lola_hermes_workspace import WorkspaceService
from lola_hermes_execution import ExecutionService,ExecBackend
from lola_hermes_web_browser import WebGateway,BrowserTool,WebTransport,BrowserBackend
from lola_hermes_memory_agents import MemoryService,SkillRegistry,TaskGraph,AgentDispatcher
from lola_hermes_scheduler_connectors import Scheduler,ConnectorBus,MCPClient,ProviderManager
from lola_hermes_media_device import MediaService,MediaBackend,DeviceBridge,DeviceBackend
from lola_hermes_integrations import IntegrationService
from lola_hermes_mobile_layout import MobileLayoutPolicy
from lola_hermes_resource_governor import ResourceGovernor
from lola_hermes_verification import ParityChecklist

@dataclass
class RuntimeBackends:
    exec: ExecBackend|None=None
    web: WebTransport|None=None
    browser: BrowserBackend|None=None
    media: MediaBackend|None=None
    android_device: DeviceBackend|None=None
    desktop_device: DeviceBackend|None=None

class HermesMobileRuntime:
    def __init__(self,backends:RuntimeBackends|None=None,allow_commands:tuple[str,...]=()):
        b=backends or RuntimeBackends()
        self.resources=ResourceGovernor()
        self.workspace=WorkspaceService()
        self.execution=ExecutionService(b.exec,allow_commands)
        self.web=WebGateway(b.web)
        self.browser=BrowserTool(b.browser)
        self.memory=MemoryService()
        self.skills=SkillRegistry()
        self.tasks=TaskGraph()
        self.agents=AgentDispatcher()
        self.scheduler=Scheduler()
        self.connectors=ConnectorBus()
        self.mcp=MCPClient(self.connectors)
        self.providers=ProviderManager()
        self.media=MediaService(b.media)
        self.android=DeviceBridge(b.android_device,"android")
        self.desktop=DeviceBridge(b.desktop_device,"desktop")
        self.integrations=IntegrationService(self.connectors)
        self.layout=MobileLayoutPolicy()
        self.verification=ParityChecklist()

    def capability_summary(self)->dict[str,bool]:
        return {
            "H1_workspace":True,"H2_execution_contract":True,"H3_web_browser_contract":True,
            "H4_memory_skills":True,"H5_agents_tasks":True,"H6_scheduler":True,
            "H7_mcp_connectors":True,"H8_media_contract":True,"H9_device_contract":True,
            "H10_integrations":True,"H11_auto_layout":True,"H12_resource_governor":True,
            "H13_verification_infra":True,
        }
