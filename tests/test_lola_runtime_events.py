import unittest

from lola_runtime_events import RuntimeEvent, event_from_dict


class RuntimeEventTests(unittest.TestCase):
    def test_round_trip(self):
        event = RuntimeEvent("s", 1, "tool.started", {"tool": "echo"})
        self.assertEqual(event_from_dict(event.as_dict()), event)

    def test_reject_unknown_kind(self):
        with self.assertRaises(ValueError):
            RuntimeEvent("s", 1, "tool.run_arbitrary_code", {})

    def test_reject_invalid_sequence(self):
        for sequence in (0, -1, True):
            with self.subTest(sequence=sequence):
                with self.assertRaises(ValueError):
                    RuntimeEvent("s", sequence, "agent.completed", {})

    def test_reject_extra_fields(self):
        with self.assertRaises(ValueError):
            event_from_dict({"session_id": "s", "sequence": 1, "kind": "agent.completed", "payload": {}, "unsafe": True})

    def test_payload_snapshot(self):
        payload = {"value": [1]}
        event = RuntimeEvent("s", 1, "request.accepted", payload)
        payload["value"].append(2)
        self.assertEqual(event.payload["value"], [1])

    def test_non_json_payload_rejected(self):
        with self.assertRaises(TypeError):
            RuntimeEvent("s", 1, "request.accepted", {"unsafe": object()})


if __name__ == "__main__":
    unittest.main()
