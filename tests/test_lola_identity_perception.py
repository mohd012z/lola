from lola_identity_perception import CAPABILITY_ID, register_identity_perception
from lola_v3_capability import CapabilityBroker, CapabilityRegistry, CapabilityStatus


def test_identity_capability_defaults_to_contract_only_and_cannot_execute():
    registry = CapabilityRegistry()
    register_identity_perception(registry, lambda payload: {"decision": "VERIFIED"})
    result = CapabilityBroker(
        registry,
        granted_permissions={"camera", "microphone"},
    ).execute(CAPABILITY_ID, {"subject": "alice"})
    assert not result.success
    assert result.status == "UNAVAILABLE"
    assert result.verification_state == "CONTRACT_ONLY"


def test_verified_identity_capability_requires_explicit_sensor_permissions():
    registry = CapabilityRegistry()
    register_identity_perception(
        registry,
        lambda payload: {"decision": "UNKNOWN", "echo": payload},
        status=CapabilityStatus.VERIFIED,
    )
    denied = CapabilityBroker(registry).execute(CAPABILITY_ID, {})
    assert not denied.success
    assert denied.status == "PERMISSION_DENIED"

    allowed = CapabilityBroker(
        registry,
        granted_permissions={"camera", "microphone"},
    ).execute(CAPABILITY_ID, {"track_id": 7})
    assert allowed.success
    assert allowed.output["decision"] == "UNKNOWN"
    assert allowed.output["echo"] == {"track_id": 7}
