# LOLA On-Demand Agent Swarm — research-only

Twelve specialist descriptors: orchestrator, research, developer, builder, tester,
repair doctor, security, memory, document AI, Android, integration, verifier.

This is a **safe orchestration foundation**, not twelve functioning LLM models.
No handler is installed by default; missing handlers return `unavailable`.
No automatic routing, scheduled jobs, network requests, tool execution or GitHub writes.

## Explicit invocation

```python
from lola_on_demand_agents import AgentId, OnDemandSwarm, TaskRequest
swarm = OnDemandSwarm({AgentId.RESEARCH: lambda prompt: "Local research placeholder"})
print(swarm.dispatch(TaskRequest(AgentId.RESEARCH, "Analyze my notes", requested_by_user=True)))
```

## Tests

```bash
python -m unittest discover -s tests -p 'test_on_demand_agents.py' -v
```

## Future integration gates

1. Register independently audited handlers with typed capability declarations.
2. Add explicit user-confirmed action grants bound to agent, resource, operation and expiry.
3. Use durable job storage with cancellation, idempotency keys and restart recovery.
4. Wire Android UI activation with explicit task confirmation.
5. Verify offline behavior, resource ceilings and permission boundaries on device.
6. Do not merge until Android Gradle tests and regression checks pass.

RM0, staging/research-only, no deployment, no Telegram sends, no paid APIs.
