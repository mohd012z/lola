import os
import tempfile
import unittest
from types import SimpleNamespace
from lola_v2_store import V2Store, VersionConflict
from lola_v2_workspace import WorkspaceRegistry
from lola_v2_retrieval import WorkspaceRetriever
from lola_v2_capabilities import CapabilityRegistry, CapabilitySpec, CapabilityState
from lola_v2_resource_governor import ResourceGovernor, ResourceSnapshot, TaskCost, ResourceDecision
from lola_v2_session import SessionStore
from lola_v2_memory import MemoryStore
from lola_v2_router import CapabilityRouter, CapabilityRequest, CognitiveRouter
from lola_v2_web import WebGateway, UnsafeTarget
from lola_v2_browser import BrowserManager
from lola_v2_tasks import TaskGraph, TaskNode
from lola_v2_artifacts import ArtifactStore
from lola_v2_connectors import ConnectorBus
from lola_v2_scheduler import Scheduler
from lola_v2_device import DeviceBridge
from lola_v2_runtime import UnifiedRuntime
class V2Tests(unittest.TestCase):
 def setUp(self): self.tmp=tempfile.TemporaryDirectory();self.db=os.path.join(self.tmp.name,'v2.db')
 def tearDown(self): self.tmp.cleanup()
 def test_store(self):
  s=V2Store(self.db);s.put_session('s',{'x':1},0);s.close();s=V2Store(self.db);self.assertEqual(s.get_session('s')['version'],1)
  with self.assertRaises(RuntimeError):
   with s.transaction():s.execute('INSERT INTO workspaces(id,root,generation) VALUES(?,?,0)',('w','/x'));raise RuntimeError()
  self.assertIsNone(s.query_one('SELECT id FROM workspaces WHERE id=?',('w',)));s.index_chunk('w','f',0,'hydraulic pump','d');self.assertEqual(len(s.search_chunks('w','hydraulic pump')),1);s.close()
 def test_workspace_retrieval(self):
  root=os.path.join(self.tmp.name,'work');os.mkdir(root);open(os.path.join(root,'a.txt'),'w').write('alpha hydraulic pump pressure');s=V2Store(self.db);wr=WorkspaceRegistry(s);self.assertEqual(wr.import_source('w',root).changed,('a.txt',));b=wr.scan_delta('w',root);self.assertEqual(b.unchanged,('a.txt',));s.index_chunk('w','a.txt',0,'alpha hydraulic pump pressure','d',b.generation);p=WorkspaceRetriever(s).retrieve('w','hydraulic pump',byte_budget=20);self.assertLessEqual(p.total_bytes,20);s.close()
 def test_capability_governor_router_memory(self):
  calls=[];reg=CapabilityRegistry();reg.register(CapabilitySpec('echo','t',loader=lambda:(calls.append(1) or (lambda p,b:p))));self.assertEqual(calls,[]);reg.load('echo');self.assertEqual(calls,[1]);self.assertNotEqual(reg.status('echo'),CapabilityState.VERIFIED)
  g=ResourceGovernor();self.assertEqual(g.evaluate(ResourceSnapshot(),TaskCost()).decision,ResourceDecision.RUN);self.assertEqual(g.evaluate(ResourceSnapshot(thermal=4),TaskCost()).workers,0)
  s=V2Store(self.db);session=SessionStore(s).create('w',{'read'},False);m=MemoryStore(s,2);[m.remember(session.id,str(i)) for i in range(3)];self.assertEqual(len(m.warm),2);self.assertEqual(CapabilityRouter(reg,ResourceGovernor()).execute(CapabilityRequest('echo','ok','read'),session,ResourceSnapshot()).value,'ok');self.assertEqual(CognitiveRouter().route(fts_hit=True),'retrieval');s.close()
 def test_web_browser_task_artifact_connector_scheduler_device_runtime(self):
  def resolver(host,port,type=None):return [(2,1,6,'',(('93.184.216.34' if host=='public.test' else '127.0.0.1'),port))]
  class R:
   def __init__(self,redirect=None,body=b''):self.redirect=redirect;self.body=body
  with self.assertRaises(UnsafeTarget):WebGateway(resolver,lambda u,i,m,b:R('https://private.test') if 'public.test' in u else R()).fetch('https://public.test')
  budget=ResourceGovernor().evaluate(ResourceSnapshot(),TaskCost());closed=[];bm=BrowserManager(lambda:SimpleNamespace(close=lambda:closed.append(1)),0);bm.open(budget);bm.expire();self.assertTrue(closed);tg=TaskGraph();tg.add(TaskNode('a',lambda:1));tg.add(TaskNode('b',lambda:2,{'a'}));self.assertEqual(tg.run(budget)['b'],2)
  s=V2Store(self.db);art=ArtifactStore(s);art.stage('a',b'x');self.assertEqual(art.commit('a'),1)
  class A:
   def capabilities(self):return {'ping','tools/list'}
   def call(self,v,p):return ['x'] if v=='tools/list' else 'pong'
  cb=ConnectorBus();cb.register('a',A());self.assertEqual(cb.mcp_tools('a'),('x',));self.assertTrue(Scheduler(s).add({'name':'x'}));
  class D:
   def execute(self,o,p):return o
  d=DeviceBridge(D());self.assertEqual(d.execute('read',{}, {'device.observe'}),'read')
  with self.assertRaises(PermissionError):d.execute('send',{}, {'device.high_impact'})
  s.close();r=UnifiedRuntime(self.db);sid=r.sessions.create().id;r.close();r=UnifiedRuntime(self.db);self.assertIsNotNone(r.sessions.load(sid));r.close()
if __name__=='__main__':unittest.main()
