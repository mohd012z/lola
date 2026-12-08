package com.lola.aigentic

/** Evidence-derived, inert candidates. No automatic activation, external tool or execution. */
internal object SkillCandidatePolicy {
    data class Candidate(val name:String,val instruction:String,val evidence:String)
    fun suggest(contractFailures:Int,verifiedAnchors:Int):List<Candidate> {
        require(contractFailures>=0&&verifiedAnchors>=0)
        return buildList {
            if(contractFailures>0)add(Candidate("patch-contract-review",
                "Locate exact source, validate JSON and unique anchor. Reject invalid output; preserve source. Record failures and run independent tests before claiming success.",
                "$contractFailures invalid patch contracts; functional improvement not evaluated"))
            if(verifiedAnchors>0)add(Candidate("functional-evidence",
                "Separate source-anchor verification from compiler and functional tests. Report actual commands, expected/actual output and unknowns. Never infer a build pass from a valid diff.",
                "$verifiedAnchors verified anchors; compilation and functional success not established"))
        }
    }
}
