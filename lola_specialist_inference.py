"""On-demand specialist intelligence adapters.

One explicit user request invokes one role through an injected approved inference
callable. No model, network, filesystem, shell or tool privileges are created here.
"""
from dataclasses import dataclass
from typing import Callable, Dict
from lola_on_demand_agents import AgentId, OnDemandSwarm

ROLE_INSTRUCTIONS = {
    AgentId.ORCHESTRATOR: "Decompose the requested task; propose specialists but do not invoke them.",
    AgentId.RESEARCH: "Analyze evidence, cite available sources, separate unknowns.",
    AgentId.DEVELOPER: "Produce reviewable code designs and patches; do not claim execution.",
    AgentId.BUILDER: "Explain reproducible builds and inspect supplied build evidence.",
    AgentId.TESTER: "Design regression and negative tests; do not claim tests ran.",
    AgentId.REPAIR: "Diagnose root causes, falsify alternatives and propose minimal repairs.",
    AgentId.SECURITY: "Threat-model code, credentials, privacy and permissions.",
    AgentId.MEMORY: "Summarize user-supplied local knowledge with provenance.",
    AgentId.DOCUMENT: "Analyze supplied document extracts; identify OCR uncertainty.",
    AgentId.ANDROID: "Review Android UI, lifecycle, Gradle, APK and device diagnostics.",
    AgentId.INTEGRATION: "Design authorized API and connector interfaces; no network calls.",
    AgentId.VERIFIER: "Independently assess evidence, test results and unresolved gaps.",
}

Inference = Callable[[str, str], str]


def make_specialist_swarm(infer: Inference) -> OnDemandSwarm:
    """Inject a previously authorized local or opt-in provider inference function.

    The callback receives (role_instruction, user_prompt). This adapter cannot
    enforce the callback's own network behavior: callers must audit the adapter.
    """
    if not callable(infer):
        raise TypeError("A callable inference adapter is required")
    handlers: Dict[AgentId, Callable[[str], str]] = {}
    for agent, instruction in ROLE_INSTRUCTIONS.items():
        def handler(prompt: str, instruction: str = instruction) -> str:
            response = infer(instruction, prompt)
            if not isinstance(response, str) or not response.strip():
                raise ValueError("Inference returned no usable text")
            return response
        handlers[agent] = handler
    return OnDemandSwarm(handlers)


@dataclass(frozen=True)
class AgentSelection:
    agent: AgentId
    description: str


def agent_catalog():
    """A static catalog suitable for an Android agent picker."""
    return tuple(AgentSelection(a, ROLE_INSTRUCTIONS[a]) for a in AgentId)
