from lola_cognitive_entry import ActorIdentity, cognitive_entry
from lola_interaction_gateway import TrustClass


def test_cognitive_entry_exposes_minima_shadow_without_switching_execution():
    actor = ActorIdentity(actor_id="human", trust_class=TrustClass.LOCAL_DEVICE)
    result = cognitive_entry(
        "cli", "status", actor,
        session_id="minima-shadow-test",
        actors={"human": actor},
    )
    assert result.status == "ANSWERED"
    assert hasattr(result, "minima_shadow")
    shadow = result.minima_shadow
    assert shadow["selected_level"] in {f"M{i}" for i in range(9)} or shadow["selected_level"] is None
    assert "reason_code" in shadow
    assert "rejected_lower_levels" in shadow
