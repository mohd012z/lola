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
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(); self.db=os.path.join(self.tmp.name,'v2.db')
    def tearDown(self): self.tmp.cleanup()
    def test_store_persistence_rollback_conflict_fts(self):
        s=V2Store(self.db); s.migrate(); s.migrate(); s.put_session('s',{'x':1},0); s.close(); s=V2Store(self.db); self.assertEqual(s.get_session('s')['version'],1)
        with self.assertRaises(RuntimeError):
            with s.transaction(): s.execute('INSERT INTO workspaces(id,root,generation) VALUES(?,?,0)',('w','/x')); raise RuntimeError()
        self.assertIsNone(s.query_one('SELECT id FROM workspaces WHERE id=?',('w',)))
        with self.assertRaises(VersionConflict): s.put_session('s',{},0)
        s.index_chunk('w','f',0,'hydraulic pump pressure','d'); self.assertEqual(len(s.search_chunks('w','hydraulic pump',5)),1); s.close()
    def test_workspace_incremental_and_retrieval(self):
        root=os.path.join(self.tmp.name,'work');os.mkdir(root);p=os.path.join(root,'a.txt');open(p,'w').write('alpha hydraulic pump pressure')
        s=V2Store(self.db); wr=WorkspaceRegistry(s); a=wr.import_source('w',root); self.assertEqual(a.changed,('a.txt',)); b=wr.scan_delta('w',root); self.assertEqual(b.unchanged,('a.txt',))
        s.index_chunk('w','a.txt',0,'alpha hydraulic pump pressure','d',b.generation); pack=WorkspaceRetriever(s).retrieve('w','hydraulic pump',byte_budget=20); self.assertLessEqual(pack.total_bytes,20); self.assertEqual(pack.items[0].file_id,'a.txt');s.close()
    def test_capabilities_lazy_and_truthful(self):
        calls=[];r=CapabilityRegistry();r.register(CapabilitySpec('x','t',loader=lambda:(calls.append('load') or (lambda p,b:p))))
        self.assertEqual(calls,[]);self.assertEqual(r.status('x'),CapabilityState.CONTRACT_ONLY);r.load('x');self.assertEqual(calls,['load']);self.assertNotEqual(r.status('x'),CapabilityState.VERIFIED);r.mark_verified('x');self.assertEqual(r.status('x'),CapabilityState.VERIFIED)
    def test_governor_cools_and_hysteresis(self):
        g=ResourceGovernor();normal=g.evaluate(ResourceSnapshot(),TaskCost());self.assertEqual(normal.decision,ResourceDecision.RUN);hot=g.evaluate(ResourceSnapshot(thermal=3),TaskCost(offloadable=False));self.assertEqual(hot.decision,ResourceDecision.CHECKPOINT);recover=g.evaluate(ResourceSnapshot(thermal=2),TaskCost());self.assertEqual(recover.decision,ResourceDecision.CHECKPOINT);critical=g.evaluate(ResourceSnapshot(thermal=4),TaskCost());self.assertEqual(critical.workers,0)
    def test_session_memory_router(self):
        s=V2Store(self.db);ss=SessionStore(s);session=ss.create('w',{'read'},False);self.assertEqual(ss.load(session.id).workspace_id,'w');m=MemoryStore(s,2);m.remember(session.id,'one');m.remember(session.id,'two');m.remember(session.id,'three');self.assertEqual(len(m.warm),2)
        reg=CapabilityRegistry();reg.register(CapabilitySpec('echo','t',loader=lambda:lambda p,b:p));router=CapabilityRouter(reg,ResourceGovernor());self.assertEqual(router.execute(CapabilityRequest('echo','ok','read'),session,ResourceSnapshot()).value,'ok');self.assertEqual(CognitiveRouter().route(fts_hit=True),'retrieval');s.close()
    def test_web_revalidates_redirect_and_blocks_private(self):
        def resolver(host,port,type=None):
            ip='93.184.216.34' if host=='public.test' else '127.0.0.1';return [(2,1,6,'',(ip,port))]
        class R:
            def __init__(self,redirect=None,body=b''):self.redirect=redirect;self.body=body
        def transport(url,ips,max_bytes,budget):return R('https://private.test/x') if 'public.test' in url else R(body=b'x')
        with self.assertRaises(UnsafeTarget):WebGateway(resolver,transport).fetch('https://public.test/')
    def test_browser_task_artifact_connector_scheduler_device(self):
        budget=ResourceGovernor().evaluate(ResourceSnapshot(),TaskCost());closed=[];bm=BrowserManager(lambda:SimpleNamespace(close=lambda:closed.append(1)),ttl=0);bm.open(budget);bm.expire();self.assertTrue(closed)
        tg=TaskGraph();tg.add(TaskNode('a',lambda:1));tg.add(TaskNode('b',lambda:2,{'a'}));self.assertEqual(tg.run(budget)['b'],2)
        s=V2Store(self.db);a=ArtifactStore(s);a.stage('a',b'x');self.assertEqual(a.commit('a'),1)
        class A:
            def capabilities(self):return {'ping','tools/list'}
            def call(self,v,p):return ['x'] if v=='tools/list' else 'pong'
        cb=ConnectorBus();cb.register('a',A());self.assertEqual(cb.call('a','ping',{}),'pong');self.assertEqual(cb.mcp_tools('a'),('x',));sch=Scheduler(s);sid=sch.add({'name':'x'});self.assertEqual(sch.list()[0]['id'],sid)
        class D:
            def execute(self,o,p):return o
        d=DeviceBridge(D());self.assertEqual(d.execute('read',{}, {'device.observe'}),'read');
        with self.assertRaises(PermissionError):d.execute('send',{}, {'device.high_impact'})
        s.close()
    def test_runtime_reopens(self):
        r=UnifiedRuntime(self.db);sid=r.sessions.create().id;r.close();r=UnifiedRuntime(self.db);self.assertIsNotNone(r.sessions.load(sid));r.close()

if __name__=='__main__':unittest.main()
