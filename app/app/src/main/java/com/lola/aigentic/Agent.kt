package com.lola.aigentic

import java.io.File

/**
 * Chat agent (AutoClaw-style, LOLA evidence discipline):
 *
 *   PLAN  -> L7 provider proposes steps from a FIXED local tool vocabulary
 *           (deterministic fallback plan when no provider: honest L0).
 *   EXEC  -> a local, deterministic executor runs each step. The LLM output
 *           is data: unknown tools are rejected, args are validated, the
 *           model can never execute code or touch storage it is not given.
 *   OBS   -> each step returns a labeled observation (E1 observed / E2
 *           cited-local). LLM text is capped at E3 inferred (epistemic
 *           fuse: a verified claim needs observation-grade evidence).
 *   ANSWER-> provider summarizes observations when available, otherwise the
 *           observations are assembled directly (labeled L0).
 *
 * Pure JVM; unit-testable against a local HTTP stub for the provider.
 */

data class AgentStep(val tool: String, val args: Map<String, String>, val rationale: String)

class ChatAgent(
    private val client: ChatClient,
    private val tools: AgentTools
) {
    class AgentError(msg: String) : Exception(msg)

    data class Result(
        val source: String,                 // "L7:<provider>" | "L0:local"
        val plan: List<AgentStep>,
        val rejected: List<String>,         // rejected steps (with reason)
        val observations: List<String>,
        val answer: String
    )

    /** Fixed tool vocabulary — the LLM can only name these. */
    val TOOL_NAMES: List<String> = tools.names()

    private fun planPrompt(request: String, context: String): String =
        "You are the planning head of LOLA Aigentic (Android). Choose 1-4 steps from THIS exact tool vocabulary " +
        "(no others exist): ${tools.names().joinToString(", ")}.\n" +
        "Each step: {\"tool\": <name>, \"args\": {<string args only>}, \"rationale\": <<=20 words>}.\n" +
        "Context: $context\n" +
        "Request: $request\n" +
        "Reply with ONLY a JSON array of step objects."

    /**
     * Strict JSON decoder for provider plans. Nested args and escaped values
     * cannot be parsed correctly using first-closing-brace regex searching.
     */
    private fun parsePlan(raw: String): List<AgentStep> {
        val input = raw.trim()
        val json = if (input.startsWith("```")) {
            val newline = input.indexOf('\n')
            val close = input.lastIndexOf("```")
            if (newline < 0 || close <= newline) throw AgentError("planner returned invalid fence")
            input.substring(newline + 1, close).trim()
        } else input
        val parsed = try {
            ChatCompletionJson.parseValue(json)
        } catch (_: IllegalArgumentException) {
            throw AgentError("planner returned invalid JSON")
        }
        val entries = parsed as? List<*> ?: throw AgentError("planner returned no JSON array")
        if (entries.isEmpty()) throw AgentError("planner produced no usable steps")
        if (entries.size > 32) throw AgentError("planner returned too many steps")
        return entries.take(6).map { entry ->
            val obj = entry as? Map<*, *> ?: throw AgentError("planner step is not an object")
            val tool = (obj["tool"] as? String)?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= 64 }
                ?: throw AgentError("planner step tool is invalid")
            val argsValue = obj["args"] as? Map<*, *>
                ?: throw AgentError("planner step args are invalid")
            if (argsValue.size > 8) throw AgentError("planner step has too many arguments")
            val args = linkedMapOf<String, String>()
            for ((key, value) in argsValue) {
                val name = key as? String ?: throw AgentError("planner argument key is invalid")
                val content = value as? String ?: throw AgentError("planner argument value is invalid")
                if (name.isBlank() || name.length > 64 || content.length > 1024)
                    throw AgentError("planner argument exceeds limits")
                args[name] = content
            }
            val rationale = (obj["rationale"] as? String).orEmpty().take(200)
            AgentStep(tool, args, rationale)
        }
    }

    /** Run the agent for [request]. [provider] null => honest L0 plan. */
    fun run(
        request: String,
        context: String,
        provider: Provider?,
        allowFileContentEgress: Boolean = false
    ): Result {
        val req = request.trim()
        if (req.isEmpty()) throw AgentError("empty request")
        val planned: List<AgentStep>
        val source: String
        if (provider != null) {
            try {
                val raw = client.complete(
                    provider,
                    listOf(ChatMessage("system", planPrompt(req, context)))
                )
                planned = parsePlan(raw)
                source = "L7:" + provider.id
            } catch (e: Exception) {
                throw AgentError("planning failed: " + e.message)
            }
        } else {
            planned = deterministicPlan(req)
            source = "L0:local"
        }
        if (planned.isEmpty()) throw AgentError("planner produced no usable steps")

        val rejected = mutableListOf<String>()
        val observations = mutableListOf<String>()
        for (step in planned.take(6)) {
            if (step.tool !in TOOL_NAMES) {
                rejected += "${step.tool}: not in tool vocabulary"
                continue
            }
            val obs = try {
                tools.execute(step)
            } catch (e: Exception) {
                rejected += "${step.tool}: ${e.message}"
                continue
            }
            observations += "[${step.tool}] ${obs.content}"
        }
        if (observations.isEmpty()) {
            return Result(source, planned, rejected, emptyList(),
                "[agent] every proposed step was rejected: " + rejected.joinToString("; "))
        }
        // Planning uses the user's request and workspace names only. Reading a
        // work/folder document yields potentially confidential *content*.
        // Never include those observations in a remote summarization prompt
        // unless the user explicitly approved this individual request.
        val eligibleForCloud = ChatHistoryPrivacy.maySummarizeRemotely(
            planned.take(6).map { it.tool }, allowFileContentEgress)
        var answer = if (provider != null && !eligibleForCloud) {
            "[Local-only observations — Work names, filenames, session details and " +
                "document contents NOT sent to the AI provider. " +
                "To request cloud analysis, approve sharing local observations for that message.]\n" +
                observations.joinToString("\n")
        } else if (provider != null) {
            try {
                client.complete(provider, buildList {
                    add(ChatMessage("system", "FINAL ANSWER: Answer the user's request using ONLY the observations provided. " +
                        "Cite which observation supports each claim. If an observation does not support a claim, say so. " +
                        "Observations: " + observations.joinToString(" | ")))
                    add(ChatMessage("user", req))
                })
            } catch (e: Exception) {
                throw AgentError("summarize failed: " + e.message)
            }
        } else {
            "[L0 local agent — no provider connected, so no AI model answered; here is what this device observed]\n" +
                observations.joinToString("\n") +
                "\n\nTo get real AI replies without downloading GGUF, open Providers (☰ → Providers) " +
                "and configure an OpenAI-compatible HTTPS service using your own credentials. " +
                "Keep it disabled until you explicitly approve external API requests."
        }
        if (rejected.isNotEmpty()) {
            answer += "\n[agent: " + rejected.size + " step(s) rejected: " +
                rejected.joinToString("; ") + "]"
        }
        return Result(source, planned, rejected, observations, answer)
    }

    /** Honest L0 planner — deterministic heuristics, no model involved. */
    fun deterministicPlan(request: String): List<AgentStep> {
        val r = request.lowercase()
        return buildList {
            if (r.contains("model") || r.contains("gguf")) add(AgentStep("list_models", emptyMap(), "models asked about"))
            if (r.contains("folder")) add(AgentStep("list_folder", emptyMap(), "folder contents asked about"))
            if (r.contains("work") || r.contains("file") || r.contains("attach")) add(AgentStep("list_works", emptyMap(), "files/workspaces asked about"))
            if (r.contains("chat") && (r.contains("hist") || r.contains("session") || r.contains("old") || r.contains("past")))
                add(AgentStep("list_sessions", emptyMap(), "history asked about"))
            add(AgentStep("status", emptyMap(), "baseline status"))
        }
    }
}

/**
 * Local tool executor — deterministic, no network, no code execution.
 * Every observation carries its evidence label (E1 observed / E2 cited-local).
 */
/**
 * Folder traversal logic, pure JVM (unit-testable without Android).
 * The Android layer supplies a [Resolver] over DocumentFile; this
 * object owns the depth/entry caps and the path-resolution rules so the
 * security-relevant behavior (segment validation, traversal rejection) is
 * tested off-device.
 */
object FolderRef {
    const val MAX_DEPTH = 3
    const val MAX_ENTRIES = 500

    /** A file node: (folder-relative path, size bytes). */
    data class FileNode(val path: String, val sizeBytes: Long)

    /** Abstraction over a folder/file node (DocumentFile on Android; a
     *  fake in JVM tests). */
    interface Resolver {
        val name: String?
        val isFolder: Boolean
        val isFile: Boolean
        /** Opaque read handle (the DocumentFile uri on Android; a token in tests). */
        val uri: String?
        fun children(): List<Resolver>
        fun child(n: String): Resolver?
        fun sizeBytes(): Long
    }

    fun list(root: Resolver, depth: Int = MAX_DEPTH): List<FileNode> {
        val out = mutableListOf<FileNode>()
        walk(root, "", 0, depth, out)
        return out
    }

    private fun walk(node: Resolver, prefix: String, level: Int, depth: Int, out: MutableList<FileNode>) {
        if (level >= depth || out.size >= MAX_ENTRIES) return
        for (child in node.children()) {
            if (out.size >= MAX_ENTRIES) break
            val name = child.name ?: continue
            if (name.startsWith(".") || name.endsWith(".") || name.contains('/') || name.contains('\\')) continue
            val p = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isFolder) walk(child, p, level + 1, depth, out)
            else out.add(FileNode(p, child.sizeBytes()))
        }
    }

    /** Resolve a folder-relative path to a file node. Rejects traversal. */
    fun resolve(root: Resolver, relPath: String): Resolver {
        val target = relPath.trim()
        if (target.isEmpty()) throw RefError("empty path")
        var node = root
        for (seg in target.split('/').filter { it.isNotEmpty() }) {
            if (seg == "." || seg == ".." || seg.contains('\\'))
                throw RefError("invalid path segment: $seg")
            node = node.child(seg) ?: throw RefError("path not found: $target")
        }
        if (!node.isFile) throw RefError("not a file: " + target)
        return node
    }

    class RefError(msg: String) : Exception(msg)
}

/**
 * Deterministic local tool executor — pure logic over the tool vocabulary.
 * Android supplies the observation lambdas (documentfile access).
 */
class AgentTools(
    private val models: () -> String,
    private val works: () -> String,
    private val sessions: () -> String,
    private val status: () -> String,
    private val readFile: (String) -> String,
    private val listFolder: (String) -> String,
    private val readFolderFile: (String, String) -> String
) {
    data class Observation(val content: String)

    fun names(): List<String> =
        listOf("status", "list_models", "list_works", "list_sessions", "read_work_file",
               "list_folder", "read_folder_file")

    fun execute(step: AgentStep): Observation {
        fun obs(s: String) = Observation(s)
        return when (step.tool) {
            "status" -> obs(status())
            "list_models" -> obs(models())
            "list_works" -> obs(works())
            "list_sessions" -> obs(sessions())
            "read_work_file" -> {
                val id = step.args["file_id"] ?: throw AgentToolsError("read_work_file needs args.file_id")
                if (id.contains('/') || id.contains('\\')) throw AgentToolsError("invalid file_id")
                obs(readFile(id))
            }
            "list_folder" -> {
                val fid = step.args["folder_id"] ?: ""
                if (fid.isNotBlank() && (fid.contains('/') || fid.contains('\\')))
                    throw AgentToolsError("invalid folder_id")
                obs(listFolder(fid))
            }
            "read_folder_file" -> {
                val fid = step.args["folder_id"] ?: throw AgentToolsError("read_folder_file needs args.folder_id")
                val name = step.args["name"] ?: throw AgentToolsError("read_folder_file needs args.name")
                obs(readFolderFile(fid, name))
            }
            else -> throw AgentToolsError("unknown tool: ${step.tool}")
        }
    }

    class AgentToolsError(msg: String) : Exception(msg)
}
