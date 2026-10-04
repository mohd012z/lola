from lola_cognitive_entry import cognitive_entry


def test_cognitive_entry_exposes_minima_shadow_without_switching_execution():
    result = cognitive_entry("status")
    assert "minima_shadow" in result
    shadow = result["minima_shadow"]
    assert shadow["selected_level"] in {f"M{i}" for i in range(9)} or shadow["selected_level"] is None
    assert "reason_code" in shadow
    assert "rejected_lower_levels" in shadow
