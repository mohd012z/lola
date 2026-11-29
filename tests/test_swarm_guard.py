import threading
import unittest
from lola_on_demand_agents import AgentId, OnDemandSwarm, TaskRequest

class SwarmGuardTests(unittest.TestCase):
    def test_nonboolean_consent_is_rejected(self):
        calls = []
        swarm = OnDemandSwarm({AgentId.RESEARCH: lambda p: calls.append(p) or 'ok'})
        for flag in ('false', 1, [], None):
            with self.subTest(flag=flag), self.assertRaises(PermissionError):
                swarm.dispatch(TaskRequest(AgentId.RESEARCH, 'test', flag))
        self.assertEqual(calls, [])

    def test_external_flag_requires_literal_false(self):
        swarm = OnDemandSwarm({AgentId.RESEARCH: lambda p: 'ok'})
        for flag in (None, 0, ''):
            with self.subTest(flag=flag), self.assertRaises(PermissionError):
                swarm.dispatch(TaskRequest(AgentId.RESEARCH, 'test', True, flag))

    def test_lookup_window_cannot_admit_second_handler(self):
        entered = threading.Event()
        release = threading.Event()
        calls = []
        outcomes = []
        class DelayedLookup(dict):
            def get(self, key):
                if threading.current_thread().name == 'first':
                    entered.set()
                    if not release.wait(3):
                        raise RuntimeError('fixture timeout')
                return super().get(key)
        swarm = OnDemandSwarm()
        swarm._handlers = DelayedLookup({AgentId.RESEARCH: lambda p: calls.append(p) or 'ok'})
        def first():
            outcomes.append(swarm.dispatch(TaskRequest(AgentId.RESEARCH, 'first', True)).status)
        t = threading.Thread(target=first, name='first')
        t.start()
        try:
            self.assertTrue(entered.wait(3))
            with self.assertRaises(RuntimeError):
                swarm.dispatch(TaskRequest(AgentId.RESEARCH, 'second', True))
        finally:
            release.set()
            t.join(3)
        self.assertEqual(calls, ['first'])
        self.assertEqual(outcomes, ['completed'])

    def test_missing_handler_releases_guard(self):
        swarm = OnDemandSwarm({AgentId.TESTER: lambda p: 'ok'})
        self.assertEqual(swarm.dispatch(TaskRequest(AgentId.RESEARCH, 'x', True)).status, 'unavailable')
        self.assertEqual(swarm.dispatch(TaskRequest(AgentId.TESTER, 'x', True)).status, 'completed')

    def test_handler_failure_releases_guard(self):
        def fail(p): raise RuntimeError('secret')
        swarm = OnDemandSwarm({AgentId.RESEARCH: fail, AgentId.TESTER: lambda p: 'ok'})
        self.assertEqual(swarm.dispatch(TaskRequest(AgentId.RESEARCH, 'x', True)).status, 'failed')
        self.assertEqual(swarm.dispatch(TaskRequest(AgentId.TESTER, 'x', True)).status, 'completed')
