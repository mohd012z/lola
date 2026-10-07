"""P1 Answer Refinery for LOLA.

Turns an existing cognitive LoopReport plus section content into a stable,
inspectable answer envelope. This is presentation/refinement only: it never
changes evidence, invents confidence, or performs hidden reasoning.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Mapping, Sequence

from lola_presentation import Answer, Section, apply_style
from lola_runtime_loop import LoopReport


@dataclass(frozen=True)
class RefinedAnswer:
    lead: str
    sections: tuple[Section, ...]
    confidence: str
    evidence_ids: tuple[str, ...]
    unknowns: tuple[str, ...]
    answer_type: str
    style: str
    needs_recheck: bool
    quarantined: bool

    def as_dict(self) -> dict:
        return {
            "lead": self.lead,
            "sections": [
                {"title": s.title, "text": s.text, "required": s.required}
                for s in self.sections
            ],
            "confidence": self.confidence,
            "evidence_ids": list(self.evidence_ids),
            "unknowns": list(self.unknowns),
            "answer_type": self.answer_type,
            "style": self.style,
            "needs_recheck": self.needs_recheck,
            "quarantined": self.quarantined,
        }


def _clean(text: str) -> str:
    return " ".join(str(text).split())


def _dedupe_sentences(text: str) -> str:
    # Conservative exact-sentence de-duplication. No semantic rewriting.
    parts = [p.strip() for p in str(text).replace("\n", " ").split(".") if p.strip()]
    seen: set[str] = set()
    out: list[str] = []
    for part in parts:
        key = part.casefold()
        if key in seen:
            continue
        seen.add(key)
        out.append(part)
    return ". ".join(out) + ("." if out else "")


def _default_text(title: str, report: LoopReport, unknowns: Sequence[str]) -> str:
    if title in {"Evidence", "Known evidence"}:
        if report.evidence_ids:
            return "Evidence: " + ", ".join(str(x) for x in report.evidence_ids)
        return "No verified evidence is attached yet."
    if title in {"Unknowns", "Limitations"}:
        return "; ".join(unknowns) if unknowns else "No explicit unknowns were supplied."
    if title in {"Verification", "Tests", "Regression"}:
        if report.needs_recheck:
            return "Recheck is required before treating this result as stable."
        return "No additional recheck was requested by the runtime."
    if title in {"Finding", "Conclusion", "Result", "Summary"}:
        return f"Runtime result: {report.stopped_by}. Evidence state: {report.confidence}."
    return "Not supplied by the answer stage."


def refine_answer(
    report: LoopReport,
    *,
    content: Mapping[str, str] | None = None,
    unknowns: Sequence[str] = (),
    style: str = "AUTO",
) -> RefinedAnswer:
    """Build a direct-first answer while preserving the runtime's truth contract."""
    content = content or {}
    ordered = report.planned_sections or ("Summary", "Evidence", "Unknowns")

    sections: list[Section] = []
    seen_titles: set[str] = set()
    for title in ordered:
        if title in seen_titles:
            continue
        seen_titles.add(title)
        raw = content.get(title, _default_text(title, report, unknowns))
        text = _dedupe_sentences(_clean(raw))
        sections.append(Section(title=title, text=text, required=True))

    # Direct answer first: use the first planned section, never an invented score.
    first = sections[0].text if sections else ""
    lead = first
    if report.quarantined:
        lead = "External material is quarantined; " + first
    elif report.confidence == "CONTRADICTED":
        lead = "Evidence is contradicted; " + first
    elif report.confidence == "UNVERIFIED":
        lead = "Unverified: " + first

    styled = apply_style(Answer(sections=tuple(sections), lead=lead), style)
    # Some legacy styles intentionally set a lead; otherwise retain direct-first lead.
    final_lead = styled.lead or lead

    return RefinedAnswer(
        lead=final_lead,
        sections=tuple(styled.sections),
        confidence=report.confidence,
        evidence_ids=tuple(str(x) for x in report.evidence_ids),
        unknowns=tuple(_clean(x) for x in unknowns if _clean(x)),
        answer_type=report.answer_type or "GENERIC",
        style=style,
        needs_recheck=report.needs_recheck,
        quarantined=report.quarantined,
    )


def run_answer_refinery_smoke() -> dict:
    from lola_runtime_loop import run_loop

    report = run_loop(
        "why does the build fail",
        verified_state={"why does the build fail": "missing dependency"},
    )
    answer = refine_answer(
        report,
        content={
            "Finding": "The build is missing a dependency. The build is missing a dependency.",
            "Root cause": "Required package is unavailable.",
            "Fix": "Restore the required package.",
        },
        unknowns=("Exact package version",),
    )
    checks = {
        "direct_first": answer.lead.startswith("The build is missing a dependency"),
        "deduplicated": answer.sections[0].text.count("missing a dependency") == 1,
        "evidence_preserved": answer.evidence_ids == report.evidence_ids,
        "confidence_preserved": answer.confidence == report.confidence,
        "section_order_preserved": tuple(s.title for s in answer.sections) == report.planned_sections,
        "unknowns_preserved": answer.unknowns == ("Exact package version",),
        "no_fake_percentage": "%" not in answer.lead,
    }
    return {"passed": all(checks.values()), "checks": checks, "check_count": len(checks)}


if __name__ == "__main__":
    import json
    print(json.dumps(run_answer_refinery_smoke(), indent=2, sort_keys=True))
