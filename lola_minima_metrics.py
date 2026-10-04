"""Independent MINIMA resource metrics; never a synthetic quality score."""
from dataclasses import dataclass,asdict
@dataclass(frozen=True)
class MinimaMetrics:
 model_calls:int=0;external_calls:int=0;agents_spawned:int=0;tool_invocations:int=0;wall_time_ms:int=0;memory_bytes:int=0;disk_writes:int=0
 def __post_init__(self):
  for k,v in asdict(self).items():
   if not isinstance(v,int) or v<0:raise ValueError(f"{k} must be a non-negative int")
def compare_minima_run(baseline:MinimaMetrics,candidate:MinimaMetrics):
 if not isinstance(baseline,MinimaMetrics) or not isinstance(candidate,MinimaMetrics):raise TypeError("metrics required")
 return {k:getattr(candidate,k)-getattr(baseline,k) for k in asdict(baseline)}
