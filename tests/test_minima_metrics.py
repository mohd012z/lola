import unittest
from lola_minima_metrics import MinimaMetrics,compare_minima_run
class MetricsTests(unittest.TestCase):
 def test_independent_deltas(self):
  b=MinimaMetrics(model_calls=3,external_calls=2,agents_spawned=4,tool_invocations=5,wall_time_ms=100,memory_bytes=1000,disk_writes=3)
  c=MinimaMetrics(model_calls=1,external_calls=0,agents_spawned=2,tool_invocations=3,wall_time_ms=80,memory_bytes=800,disk_writes=1)
  d=compare_minima_run(b,c);self.assertEqual(d["model_calls"],-2);self.assertEqual(d["memory_bytes"],-200);self.assertNotIn("score",d)
 def test_negative_metric_rejected(self):
  with self.assertRaises(ValueError):MinimaMetrics(model_calls=-1)
if __name__=="__main__":unittest.main()
