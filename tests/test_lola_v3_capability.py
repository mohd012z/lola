import time
import unittest

from lola_v3_capability import (
    Capability,
    CapabilityBroker,
    CapabilityRegistry,
    CapabilityStatus,
    CapabilityUnavailable,
    DuplicateCapability,
    LegacyCapabilityAdapter,
    RiskClass,
)


class CapabilityRegistryTests(unittest.TestCase):
    def test_registry_is_single_truth_for_discovery_and_execution(self):
        registry = CapabilityRegistry()
        cap = Capability("echo", lambda payload: {"echo": payload}, status=CapabilityStatus.VERIFIED)
        registry.register(cap)
        self.assertEqual(["echo"], [c.capability_id for c in registry.discover()])
        self.assertIs(cap, registry.require("echo"))

    def test_duplicate_registration_is_rejected(self):
        registry = CapabilityRegistry()
        registry.register(Capability("echo", lambda payload: payload))
        with self.assertRaises(DuplicateCapability):
            registry.register(Capability("echo", lambda payload: payload))

    def test_unverified_capability_returns_controlled_failure(self):
        registry = CapabilityRegistry()
        registry.register(Capability("draft", lambda payload: payload, status=CapabilityStatus.AVAILABLE))
        result = CapabilityBroker(registry).execute("draft", {"x": 1})
        self.assertFalse(result.success)
        self.assertEqual("UNAVAILABLE", result.status)

    def test_verified_capability_returns_structured_result(self):
        registry = CapabilityRegistry()
        registry.register(Capability("echo", lambda payload: {"echo": payload}, status=CapabilityStatus.VERIFIED))
        result = CapabilityBroker(registry).execute("echo", "hello")
        self.assertTrue(result.success)
        self.assertEqual({"echo": "hello"}, result.output)
        self.assertEqual("echo", result.capability_id)
        self.assertGreaterEqual(result.duration_ms, 0)

    def test_permissions_are_enforced_before_handler(self):
        calls = []
        registry = CapabilityRegistry()
        registry.register(Capability("write", lambda payload: calls.append(payload), status=CapabilityStatus.VERIFIED, permissions=frozenset({"workspace.write"}), risk_class=RiskClass.HIGH))
        result = CapabilityBroker(registry, granted_permissions=frozenset()).execute("write", "unsafe")
        self.assertFalse(result.success)
        self.assertEqual("PERMISSION_DENIED", result.status)
        self.assertEqual([], calls)

    def test_handler_exception_is_isolated(self):
        registry = CapabilityRegistry()
        def boom(_):
            raise RuntimeError("boom")
        registry.register(Capability("boom", boom, status=CapabilityStatus.VERIFIED))
        result = CapabilityBroker(registry).execute("boom", None)
        self.assertFalse(result.success)
        self.assertEqual("FAILED", result.status)
        self.assertIn("boom", result.error)

    def test_timeout_is_reported_without_crashing_broker(self):
        registry = CapabilityRegistry()
        def slow(_):
            time.sleep(0.05)
            return "late"
        registry.register(Capability("slow", slow, status=CapabilityStatus.VERIFIED, timeout_seconds=0.01))
        result = CapabilityBroker(registry).execute("slow", None)
        self.assertFalse(result.success)
        self.assertEqual("TIMEOUT", result.status)

    def test_cancelled_request_never_calls_handler(self):
        calls = []
        registry = CapabilityRegistry()
        registry.register(Capability("echo", lambda value: calls.append(value), status=CapabilityStatus.VERIFIED, cancellation_support=True))
        result = CapabilityBroker(registry).execute("echo", "x", cancelled=lambda: True)
        self.assertFalse(result.success)
        self.assertEqual("CANCELLED", result.status)
        self.assertEqual([], calls)

    def test_legacy_adapter_is_not_verified_by_registration(self):
        adapted = LegacyCapabilityAdapter("legacy.upper", lambda value: value.upper()).capability()
        self.assertEqual(CapabilityStatus.READY, adapted.status)
        registry = CapabilityRegistry()
        registry.register(adapted)
        result = CapabilityBroker(registry).execute("legacy.upper", "lola")
        self.assertFalse(result.success)
        self.assertEqual("UNAVAILABLE", result.status)

    def test_verified_legacy_adapter_preserves_callable(self):
        old_engine = lambda value: value.upper()
        adapted = LegacyCapabilityAdapter("legacy.upper", old_engine).capability(status=CapabilityStatus.VERIFIED)
        registry = CapabilityRegistry()
        registry.register(adapted)
        result = CapabilityBroker(registry).execute("legacy.upper", "lola")
        self.assertTrue(result.success)
        self.assertEqual(old_engine("lola"), result.output)


if __name__ == "__main__":
    unittest.main()
