"""Stack verification — re-prove the whole New LOLA chain imports + works.

docs/superpowers/specs/delta-observe-and-stack-verify.md, Module T.

Post-merge deliverable: the single "the chain holds together" re-check.
Imports every New LOLA module (the #42-#52 set), runs the full-chain
smoke (#51), and runs a delta-observe cycle (#52). Returns per-module
import status + per-stage ok flags + overall passed. Runnable on the
stack branch and, post-merge, on main.
"""
from __future__ import annotations

import importlib

# The New LOLA module set, in dependency-light order.
_MODULES = (
    "lola_delta_memory", "lola_reasoning_layout",
    "lola_interaction_gateway", "lola_epistemic_fuse",
    "lola_novelty", "lola_cognition_ladder", "lola_learning_gate",
    "lola_radar_scan", "lola_parallelism_planner", "lola_cognitive_budget",
    "lola_presentation",
    "lola_fast_triage", "lola_research_stages", "lola_evidence_bus",
    "lola_runtime_loop", "lola_answer_planner", "lola_agent_roles",
    "lola_observe", "lola_recheck", "lola_cognitive_loop",
    "lola_cognitive_entry", "lola_full_chain_smoke",
    "lola_delta_observe",
    "lola_code_intel",
    "lola_candidate",
    "lola_causal_codegraph",
    "lola_concurrent_learning",
    "lola_environment_fabric",
    "lola_lks",
    "lola_model_tiers",
    "lola_gguf",
    "lola_capability_envelope",
    "lola_preferences",
    "lola_minima", "lola_minima_metrics", "lola_minima_shadow",
    "lola_cir",
    "lola_cognitive_store",
    "lola_cognitive_blackboard",
    "lola_cee",
    "lola_structural_transfer",
    "lola_immunity_admission",
    "lola_adaptive_execution",
    "lola_task_state",
    "lola_candidate_ir",
    "lola_trusted_edge",
    "lola_gap_package",
    "lola_tiny_encoder",
    "lola_neural_fallback",
    "lola_knowledge_compiler",
    "lola_learn_once",
    "lola_mobile_opt",
    "lola_live_knowledge",
    "lola_cognitive_skill",
    "lola_cognitive_vm",
    "lola_lcf_file",
    "lola_gguf_competition",
    "lola_android_runtime",
    "lola_android_runtime_controller",
    "lola_android_credentials",
    "lola_android_provider_factory",
    "lola_android_minda_defaults",
    "lola_android_multi_turn",
    "lola_android_tool_calls",
    "lola_android_tool_agent",
    "lola_android_brain_tool_agent",
    "lola_android_agent_ui",
    "lola_android_provider_state",
    "lola_android_privacy_classifier",
    "lola_android_lifecycle_cancellation",
    "lola_android_cee_integration",
    "lola_android_claim_hybrid_validation",
    "lola_android_adversarial_suite",
    "lola_android_chat_attachments",
    "lola_android_document_ocr",
    "lola_android_chat_history",
    "lola_android_chatgpt_api",
    "lola_android_aigentic_ui",
    "lola_android_v2_shell",
    "lola_android_offline_deepdive",
    "lola_decisive_experiment",
)


def _import_ok(name: str) -> bool:
    try:
        importlib.import_module(name)
        return True
    except Exception:
        return False


def _full_chain_ok() -> bool:
    try:
        from lola_full_chain_smoke import run_full_chain_smoke
        return bool(run_full_chain_smoke()["passed"])
    except Exception:
        return False


def _delta_observe_ok() -> bool:
    try:
        from lola_delta_observe import PredictionErrorStore, run_recheck
        res = run_recheck(PredictionErrorStore(), [100, 100, 100])
        return (
            len(res["cycles"]) == 3
            and abs(res["cycles"][0]["prediction_error"] - 100.0) < 1e-9
            and res["converged_prediction"] > 0.0
        )
    except Exception:
        return False


def _code_intel_ok() -> bool:
    try:
        from lola_code_intel import run_code_intel_smoke
        return bool(run_code_intel_smoke()["passed"])
    except Exception:
        return False


def _candidate_ok() -> bool:
    try:
        from lola_candidate import run_candidate_smoke
        return bool(run_candidate_smoke()["passed"])
    except Exception:
        return False


def _causal_graph_ok() -> bool:
    try:
        from lola_causal_codegraph import run_causal_codegraph_smoke
        return bool(run_causal_codegraph_smoke()["passed"])
    except Exception:
        return False


def _concurrent_learning_ok() -> bool:
    try:
        from lola_concurrent_learning import run_concurrent_learning_smoke
        return bool(run_concurrent_learning_smoke()["passed"])
    except Exception:
        return False


def _lks_ok() -> bool:
    try:
        from lola_lks import run_lks_smoke
        return bool(run_lks_smoke()["passed"])
    except Exception:
        return False


def _model_tiers_ok() -> bool:
    try:
        from lola_model_tiers import run_model_tiers_smoke
        return bool(run_model_tiers_smoke()["passed"])
    except Exception:
        return False

def _gguf_ok() -> bool:
    try:
        from lola_gguf import run_gguf_smoke
        return bool(run_gguf_smoke()["passed"])
    except Exception:
        return False


def _envelope_ok() -> bool:
    try:
        from lola_capability_envelope import run_envelope_smoke
        return bool(run_envelope_smoke()["passed"])
    except Exception:
        return False


def _preferences_ok() -> bool:
    try:
        from lola_preferences import run_preferences_smoke
        return bool(run_preferences_smoke()["passed"])
    except Exception:
        return False


def _lcf_cee_ok() -> bool:
    try:
        from lola_lcf_cee_smoke import run_lcf_cee_smoke
        return bool(run_lcf_cee_smoke()["passed"])
    except Exception:
        return False


def _structural_transfer_ok() -> bool:
    try:
        from lola_structural_transfer import run_structural_transfer_smoke
        return bool(run_structural_transfer_smoke()["passed"])
    except Exception:
        return False


def _immunity_ok() -> bool:
    try:
        from lola_immunity_admission import run_immunity_smoke
        return bool(run_immunity_smoke()["passed"])
    except Exception:
        return False


def _adaptive_execution_ok() -> bool:
    try:
        from lola_adaptive_execution import run_adaptive_smoke
        return bool(run_adaptive_smoke()["passed"])
    except Exception:
        return False


def _trusted_edge_ok() -> bool:
    try:
        from lola_trusted_edge import run_trusted_edge_smoke
        return bool(run_trusted_edge_smoke()["passed"])
    except Exception:
        return False


def _neural_fallback_ok() -> bool:
    try:
        from lola_tiny_encoder import run_tiny_encoder_smoke
        from lola_neural_fallback import run_neural_fallback_smoke
        return (bool(run_tiny_encoder_smoke()["passed"])
                and bool(run_neural_fallback_smoke()["passed"]))
    except Exception:
        return False


def _knowledge_compiler_ok() -> bool:
    try:
        from lola_knowledge_compiler import run_knowledge_compiler_smoke
        return bool(run_knowledge_compiler_smoke()["passed"])
    except Exception:
        return False


def _learn_once_ok() -> bool:
    try:
        from lola_learn_once import run_learn_once_smoke
        return bool(run_learn_once_smoke()["passed"])
    except Exception:
        return False


def _mobile_opt_ok() -> bool:
    try:
        from lola_mobile_opt import run_mobile_opt_smoke
        return bool(run_mobile_opt_smoke()["passed"])
    except Exception:
        return False


def _live_knowledge_ok() -> bool:
    try:
        from lola_live_knowledge import run_live_knowledge_smoke
        return bool(run_live_knowledge_smoke()["passed"])
    except Exception:
        return False


def _cognitive_skill_ok() -> bool:
    try:
        from lola_cognitive_skill import run_cognitive_skill_smoke
        return bool(run_cognitive_skill_smoke()["passed"])
    except Exception:
        return False


def _cognitive_vm_ok() -> bool:
    try:
        from lola_cognitive_vm import run_cognitive_vm_smoke
        return bool(run_cognitive_vm_smoke()["passed"])
    except Exception:
        return False


def _lcf_file_ok() -> bool:
    try:
        from lola_lcf_file import run_lcf_file_smoke
        return bool(run_lcf_file_smoke()["passed"])
    except Exception:
        return False


def _gguf_competition_ok() -> bool:
    try:
        from lola_gguf_competition import run_gguf_competition_smoke
        return bool(run_gguf_competition_smoke()["passed"])
    except Exception:
        return False


def _android_runtime_ok() -> bool:
    try:
        from lola_android_runtime import run_android_runtime_smoke
        return bool(run_android_runtime_smoke()["passed"])
    except Exception:
        return False


def _android_runtime_controller_ok() -> bool:
    try:
        from lola_android_runtime_controller import run_android_runtime_controller_smoke
        return bool(run_android_runtime_controller_smoke()["passed"])
    except Exception:
        return False


def _android_credentials_ok() -> bool:
    try:
        from lola_android_credentials import run_android_credentials_smoke
        return bool(run_android_credentials_smoke()["passed"])
    except Exception:
        return False


def _android_provider_factory_ok() -> bool:
    try:
        from lola_android_provider_factory import run_android_provider_factory_smoke
        return bool(run_android_provider_factory_smoke()["passed"])
    except Exception:
        return False


def _android_minda_defaults_ok() -> bool:
    try:
        from lola_android_minda_defaults import run_android_minda_defaults_smoke
        return bool(run_android_minda_defaults_smoke()["passed"])
    except Exception:
        return False


def _android_multi_turn_ok() -> bool:
    try:
        from lola_android_multi_turn import run_android_multi_turn_smoke
        return bool(run_android_multi_turn_smoke()["passed"])
    except Exception:
        return False


def _android_tool_calls_ok() -> bool:
    try:
        from lola_android_tool_calls import run_android_tool_calls_smoke
        return bool(run_android_tool_calls_smoke()["passed"])
    except Exception:
        return False


def _android_tool_agent_ok() -> bool:
    try:
        from lola_android_tool_agent import run_android_tool_agent_smoke
        return bool(run_android_tool_agent_smoke()["passed"])
    except Exception:
        return False


def _android_brain_tool_agent_ok() -> bool:
    try:
        from lola_android_brain_tool_agent import run_android_brain_tool_agent_smoke
        return bool(run_android_brain_tool_agent_smoke()["passed"])
    except Exception:
        return False


def _android_agent_ui_ok() -> bool:
    try:
        from lola_android_agent_ui import run_android_agent_ui_smoke
        return bool(run_android_agent_ui_smoke()["passed"])
    except Exception:
        return False


def _android_provider_state_ok() -> bool:
    try:
        from lola_android_provider_state import run_android_provider_state_smoke
        return bool(run_android_provider_state_smoke()["passed"])
    except Exception:
        return False


def _privacy_classifier_ok() -> bool:
    try:
        from lola_android_privacy_classifier import run_android_privacy_classifier_smoke
        return bool(run_android_privacy_classifier_smoke()["passed"])
    except Exception:
        return False


def _android_document_ocr_ok() -> bool:
    try:
        from lola_android_document_ocr import run_android_document_ocr_smoke
        return bool(run_android_document_ocr_smoke()["passed"])
    except Exception:
        return False


def _android_chat_history_ok() -> bool:
    try:
        from lola_android_chat_history import run_android_chat_history_smoke
        return bool(run_android_chat_history_smoke()["passed"])
    except Exception:
        return False


def _android_chatgpt_api_ok() -> bool:
    try:
        from lola_android_chatgpt_api import run_android_chatgpt_api_smoke
        return bool(run_android_chatgpt_api_smoke()["passed"])
    except Exception:
        return False


def _android_aigentic_ui_ok() -> bool:
    try:
        from lola_android_aigentic_ui import run_android_aigentic_ui_smoke
        return bool(run_android_aigentic_ui_smoke()["passed"])
    except Exception:
        return False


def _android_v2_shell_ok() -> bool:
    try:
        from lola_android_v2_shell import run_android_v2_shell_smoke
        return bool(run_android_v2_shell_smoke()["passed"])
    except Exception:
        return False


def _android_offline_deepdive_ok() -> bool:
    try:
        from lola_android_offline_deepdive import run_android_offline_deepdive_smoke
        return bool(run_android_offline_deepdive_smoke()["passed"])
    except Exception:
        return False


def _lifecycle_cancellation_ok() -> bool:
    try:
        from lola_android_lifecycle_cancellation import run_android_lifecycle_cancellation_smoke
        return bool(run_android_lifecycle_cancellation_smoke()["passed"])
    except Exception:
        return False


def _cee_integration_ok() -> bool:
    try:
        from lola_android_cee_integration import run_android_cee_integration_smoke
        return bool(run_android_cee_integration_smoke()["passed"])
    except Exception:
        return False


def _claim_hybrid_validation_ok() -> bool:
    try:
        from lola_android_claim_hybrid_validation import run_android_claim_hybrid_validation_smoke
        return bool(run_android_claim_hybrid_validation_smoke()["passed"])
    except Exception:
        return False


def _adversarial_suite_ok() -> bool:
    try:
        from lola_android_adversarial_suite import run_android_adversarial_suite_smoke
        return bool(run_android_adversarial_suite_smoke()["passed"])
    except Exception:
        return False


def _decisive_experiment_ok() -> bool:
    try:
        from lola_decisive_experiment import run_decisive_smoke
        return bool(run_decisive_smoke()["passed"])
    except Exception:
        return False


def verify_merged_stack() -> dict:
    modules = {name: _import_ok(name) for name in _MODULES}
    stages = {
        "full_chain_smoke": _full_chain_ok(),
        "delta_observe": _delta_observe_ok(),
        "code_intel": _code_intel_ok(),
        "candidate": _candidate_ok(),
        "causal_graph": _causal_graph_ok(),
        "concurrent_learning": _concurrent_learning_ok(),
        "lks": _lks_ok(),
        "model_tiers": _model_tiers_ok(),
        "gguf": _gguf_ok(),
        "envelope": _envelope_ok(),
        "preferences": _preferences_ok(),
        "lcf_cee": _lcf_cee_ok(),
        "structural_transfer": _structural_transfer_ok(),
        "immunity": _immunity_ok(),
        "adaptive_execution": _adaptive_execution_ok(),
        "trusted_edge": _trusted_edge_ok(),
        "neural_fallback": _neural_fallback_ok(),
        "knowledge_compiler": _knowledge_compiler_ok(),
        "learn_once": _learn_once_ok(),
        "mobile_opt": _mobile_opt_ok(),
        "live_knowledge": _live_knowledge_ok(),
        "cognitive_skill": _cognitive_skill_ok(),
        "cognitive_vm": _cognitive_vm_ok(),
        "lcf_file": _lcf_file_ok(),
        "gguf_competition": _gguf_competition_ok(),
        "android_runtime": _android_runtime_ok(),
        "android_runtime_controller": _android_runtime_controller_ok(),
        "android_credentials": _android_credentials_ok(),
        "android_provider_factory": _android_provider_factory_ok(),
        "android_minda_defaults": _android_minda_defaults_ok(),
        "android_multi_turn": _android_multi_turn_ok(),
        "android_tool_calls": _android_tool_calls_ok(),
        "android_tool_agent": _android_tool_agent_ok(),
        "android_brain_tool_agent": _android_brain_tool_agent_ok(),
        "android_agent_ui": _android_agent_ui_ok(),
        "android_provider_state": _android_provider_state_ok(),
        "privacy_classifier": _privacy_classifier_ok(),
        "android_document_ocr": _android_document_ocr_ok(),
        "android_chat_history": _android_chat_history_ok(),
        "android_chatgpt_api": _android_chatgpt_api_ok(),
        "android_aigentic_ui": _android_aigentic_ui_ok(),
        "android_v2_shell": _android_v2_shell_ok(),
        "android_offline_deepdive": _android_offline_deepdive_ok(),
        "lifecycle_cancellation": _lifecycle_cancellation_ok(),
        "cee_integration": _cee_integration_ok(),
        "claim_hybrid_validation": _claim_hybrid_validation_ok(),
        "adversarial_suite": _adversarial_suite_ok(),
        "decisive_experiment": _decisive_experiment_ok(),
    }
    passed = all(modules.values()) and all(stages.values())
    return {
        "passed": passed,
        "modules": modules,
        "stages": stages,
        "module_count": len(modules),
        "missing_modules": sorted(n for n, ok in modules.items() if not ok),
        "failed_stages": sorted(s for s, ok in stages.items() if not ok),
    }


if __name__ == "__main__":
    import json
    print(json.dumps(verify_merged_stack(), indent=2,
                     ensure_ascii=False, sort_keys=True))