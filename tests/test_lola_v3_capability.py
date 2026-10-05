import unittest

from lola_v3_capability import (
    Capability,
    CapabilityBroker,
    CapabilityRegistry,
    CapabilityStatus,
    CapabilityUnavailable,
    DuplicateCapability,
    LegacyCapabilityAdapter,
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

    def test_unverified_capability_cannot_execute(self):
        registry = CapabilityRegistry()
        registry.register(Capability("draft", lambda payload: payload, status=CapabilityStatus.AVAILABLE))
        broker = CapabilityBroker(registry)
        with self.assertRaises(CapabilityUnavailable):
            broker.execute("draft", {"x": 1})

    def test_verified_capability_executes_through_broker(self):
        registry = CapabilityRegistry()
        registry.register(Capability("echo", lambda payload: {"echo": payload}, status=CapabilityStatus.VERIFIED))
        result = CapabilityBroker(registry).execute("echo", "hello")
        self.assertEqual({"echo": "hello"}, result)

    def test_permissions_are_enforced_before_handler(self):
        calls = []
        registry = CapabilityRegistry()
        registry.register(Capability("write", lambda payload: calls.append(payload), status=CapabilityStatus.VERIFIED, permissions=frozenset({"workspace.write"})))
        broker = CapabilityBroker(registry, granted_permissions=frozenset())
        with self.assertRaises(PermissionError):
            broker.execute("write", "unsafe")
        self.assertEqual([], calls)

    def test_legacy_adapter_preserves_existing_callable(self):
        def old_engine(value):
            return value.upper()
        adapted = LegacyCapabilityAdapter("legacy.upper", old_engine, permissions=frozenset()).capability()
        registry = CapabilityRegistry()
        registry.register(adapted)
        result = CapabilityBroker(registry).execute("legacy.upper", "lola")
        self.assertEqual("LOLA", result)


if __name__ == "__main__":
    unittest.main()
