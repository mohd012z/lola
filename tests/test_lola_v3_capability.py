import tempfile
import time
import unittest
from pathlib import Path
from lola_python_capabilities import header, urls
from lola_python_path_doctor import analyze
from lola_v3_capability import Capability, CapabilityBroker, CapabilityRegistry, CapabilityStatus, DuplicateCapability, LegacyCapabilityAdapter, RiskClass

class CapabilityRegistryTests(unittest.TestCase):
    def test_registry_truth_and_duplicate(self):
        r=CapabilityRegistry(); c=Capability("echo",lambda x:x,status=CapabilityStatus.VERIFIED); r.register(c)
        self.assertIs(c,r.require("echo")); self.assertEqual(["echo"],[x.capability_id for x in r.discover()])
        with self.assertRaises(DuplicateCapability): r.register(c)
    def test_unknown_and_unverified_controlled(self):
        r=CapabilityRegistry(); b=CapabilityBroker(r); self.assertEqual("UNAVAILABLE",b.execute("missing",None).status)
        r.register(Capability("draft",lambda x:x,status=CapabilityStatus.READY)); self.assertEqual("UNAVAILABLE",b.execute("draft",None).status)
    def test_structured_result(self):
        r=CapabilityRegistry(); r.register(Capability("echo",lambda x:{"echo":x},status=CapabilityStatus.VERIFIED)); x=CapabilityBroker(r).execute("echo","hi")
        self.assertTrue(x.success); self.assertEqual({"echo":"hi"},x.output); self.assertGreaterEqual(x.duration_ms,0)
    def test_permission_gate(self):
        calls=[]; r=CapabilityRegistry(); r.register(Capability("write",lambda x:calls.append(x),status=CapabilityStatus.VERIFIED,permissions=frozenset({"workspace.write"}),risk_class=RiskClass.HIGH))
        x=CapabilityBroker(r).execute("write","x"); self.assertEqual("PERMISSION_DENIED",x.status); self.assertEqual([],calls)
    def test_exception_recovery(self):
        r=CapabilityRegistry()
        def boom(_): raise RuntimeError("boom")
        r.register(Capability("boom",boom,status=CapabilityStatus.VERIFIED)); r.register(Capability("ok",lambda x:x,status=CapabilityStatus.VERIFIED)); b=CapabilityBroker(r)
        self.assertEqual("FAILED",b.execute("boom",None).status); self.assertEqual("ok",b.execute("ok","ok").output)
    def test_timeout_cancel(self):
        r=CapabilityRegistry(); r.register(Capability("slow",lambda _:time.sleep(.05),status=CapabilityStatus.VERIFIED,timeout_seconds=.01)); r.register(Capability("cancel",lambda x:x,status=CapabilityStatus.VERIFIED,cancellation_support=True)); b=CapabilityBroker(r)
        self.assertEqual("TIMEOUT",b.execute("slow",None).status); self.assertEqual("CANCELLED",b.execute("cancel",None,cancelled=lambda:True).status)
    def test_adapter_defaults_ready(self):
        c=LegacyCapabilityAdapter("legacy.upper",lambda x:x.upper()).capability(); self.assertEqual(CapabilityStatus.READY,c.status)
    def test_real_read_parity(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"a.py"; p.write_text('#!/usr/bin/env python3\n"""sample"""\n',encoding="utf-8"); direct=header(p)
            r=CapabilityRegistry(); r.register(LegacyCapabilityAdapter("python.header",header).capability(status=CapabilityStatus.VERIFIED)); x=CapabilityBroker(r).execute("python.header",p)
            self.assertTrue(x.success); self.assertEqual(direct,x.output)
    def test_real_analysis_parity(self):
        with tempfile.TemporaryDirectory() as d:
            Path(d,"a.py").write_text('import json\ndef f():\n return 1\n',encoding="utf-8"); direct=analyze(d)
            r=CapabilityRegistry(); r.register(LegacyCapabilityAdapter("python.analyze",analyze).capability(status=CapabilityStatus.VERIFIED)); x=CapabilityBroker(r).execute("python.analyze",d)
            self.assertTrue(x.success); self.assertEqual(direct,x.output)
    def test_write_action_parity_and_permission(self):
        with tempfile.TemporaryDirectory() as d:
            target=Path(d)/"out.txt"
            def write(payload):
                path,text=payload; Path(path).write_text(text,encoding="utf-8"); return Path(path).read_text(encoding="utf-8")
            cap=LegacyCapabilityAdapter("workspace.write",write,permissions=frozenset({"workspace.write"}),risk_class=RiskClass.HIGH).capability(status=CapabilityStatus.VERIFIED); r=CapabilityRegistry(); r.register(cap)
            self.assertEqual("PERMISSION_DENIED",CapabilityBroker(r).execute("workspace.write",(target,"hello")).status); self.assertFalse(target.exists())
            x=CapabilityBroker(r,granted_permissions={"workspace.write"}).execute("workspace.write",(target,"hello")); self.assertTrue(x.success); self.assertEqual("hello",x.output)
    def test_malformed_payload_isolated(self):
        r=CapabilityRegistry(); r.register(LegacyCapabilityAdapter("python.urls",urls).capability(status=CapabilityStatus.VERIFIED)); x=CapabilityBroker(r).execute("python.urls",None)
        self.assertFalse(x.success); self.assertEqual("FAILED",x.status)

if __name__=="__main__": unittest.main()
