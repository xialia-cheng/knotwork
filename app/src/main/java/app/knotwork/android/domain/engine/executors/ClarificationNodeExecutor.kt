package app.knotwork.android.domain.engine.executors

import app.knotwork.android.domain.constants.DefaultPrompts
import app.knotwork.android.domain.engine.CloudErrorSanitizer
import app.knotwork.android.domain.engine.LlmInferenceEngine
import app.knotwork.android.domain.engine.structured.CloudStructuredInferenceClientFactory
import app.knotwork.android.domain.engine.structured.ReasoningBlockSplitter
import app.knotwork.android.domain.models.AgentOrchestratorState
import app.knotwork.android.domain.models.ClarificationOutcome
import app.knotwork.android.domain.models.ClarificationRequest
import app.knotwork.android.domain.models.ConsoleEventType
import app.knotwork.android.domain.models.ExecutionScope
import app.knotwork.android.domain.models.NodeExecutionResult
import app.knotwork.android.domain.models.NodeModel
import app.knotwork.android.domain.models.NodeOutput
import app.knotwork.android.domain.models.NodeType
import app.knotwork.android.domain.models.PendingInteraction
import app.knotwork.android.domain.models.PendingInteractionKind
import app.knotwork.android.domain.models.Result
import app.knotwork.android.domain.models.TriggerHitlEvent
import app.knotwork.android.domain.models.TriggerHitlResolution
import app.knotwork.android.domain.repositories.ClarificationRepository
import app.knotwork.android.domain.repositories.PendingInteractionRepository
import app.knotwork.android.domain.services.ClarificationNotifier
import app.knotwork.android.domain.usecases.LoadModelUseCase
import app.knotwork.android.domain.usecases.RecordTriggerHitlEventUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.json.JSONException
import org.json.JSONObject
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

/**
 * Executor for [NodeType.CLARIFICATION] nodes.
 *
 * The node generates a context-aware clarifying question (and an optional list of
 * answer options) on the fly using the configured cloud provider or local LLM engine,
 * then suspends the pipeline until the user replies via [ClarificationRepository]
 * (or the timeout elapses and the repository returns the default answer).
 */
class ClarificationNodeExecutor @Inject constructor(
    private val llmEngine: LlmInferenceEngine,
    private val loadModelUseCase: LoadModelUseCase,
    private val clarificationRepository: ClarificationRepository,
    private val pendingInteractionRepository: PendingInteractionRepository,
    private val clarificationNotifier: ClarificationNotifier,
    private val recordTriggerHitlEvent: RecordTriggerHitlEventUseCase,
    private val cloudStructuredFactory: CloudStructuredInferenceClientFactory =
        CloudStructuredInferenceClientFactory { _, _ -> null },
) : NodeExecutor {

    override fun execute(
        node: NodeModel,
        inputText: String,
        sessionId: String,
        originalPrompt: String,
        runId: String?,
        scope: ExecutionScope,
    ): Flow<NodeOutput> = flow {
        // A resumed run carries the user's one-shot answer for the question
        // this node parked on — return it directly, without re-running
        // question inference. The record never survives its first
        // consumption attempt; an unanswered record (a resume that did not
        // come through the answer path) falls through to a fresh question.
        val parked = consumeParkedAnswer(runId)
        if (parked != null) {
            val (parkedQuestion, parkedAnswer) = parked
            // Settles the gate this run parked on in an earlier process, which
            // counted itself then.
            recordTriggerHitlEvent(runId, TriggerHitlEvent.Resolved(TriggerHitlResolution.ANSWERED))
            emit(
                NodeOutput.Result(
                    NodeExecutionResult(outputText = pairQuestionWithAnswer(parkedQuestion, parkedAnswer)),
                ),
            )
            return@flow
        }

        val instruction = node.systemPrompt
            ?: DefaultPrompts.CLARIFICATION_PROMPT
        val fullPrompt = "$instruction\n\nCONTEXT FROM PREVIOUS NODE:\n$inputText\n\nRESPONSE (JSON only):\n"

        val accumulatedResponse = StringBuilder()
        val onToken: suspend (String) -> Unit = { token ->
            accumulatedResponse.append(token)
            emit(NodeOutput.State(AgentOrchestratorState.Thinking(accumulatedResponse.toString())))
        }
        val providerId = node.cloudProvider?.takeIf { it.isNotBlank() }
        val resolvedCloud = if (providerId != null) {
            cloudStructuredFactory.createForConfig(providerId, onToken)
        } else {
            null
        }
        if (providerId != null && resolvedCloud == null) {
            emit(
                NodeOutput.Console(
                    ConsoleEventType.Error,
                    "Cloud provider '$providerId' unavailable for '${node.label}'; falling back to the local model",
                ),
            )
        }

        try {
            if (resolvedCloud != null) {
                val (provider, cloudClient) = resolvedCloud
                scope.inference.cloudCall(provider.id, model = null)
                val raw = cloudClient.infer(fullPrompt, temperature = null)
                if (accumulatedResponse.isEmpty() && raw.isNotEmpty()) {
                    accumulatedResponse.append(raw)
                }
            } else {
                val loadResult = loadModelUseCase(node.modelPath)
                if (loadResult is Result.Error) {
                    val errorMsg = "Error loading local model for clarification node"
                    emit(NodeOutput.State(AgentOrchestratorState.Error(errorMsg)))
                    emit(NodeOutput.Result(NodeExecutionResult(error = errorMsg)))
                    return@flow
                }
                scope.inference.local(llmEngine, fullPrompt).collect { token -> onToken(token) }
            }
        } catch (e: CancellationException) {
            // Re-throw to preserve structured-concurrency cancellation. Catching `Exception`
            // below would otherwise swallow it and the caller would never see the cancel.
            throw e
        } catch (e: Exception) {
            val safeMessage = CloudErrorSanitizer.sanitize(e)
            Timber.tag(TAG).e(
                "[NODE_ERR] type=%s id=%s error during clarification generation: %s",
                node.type.name,
                node.id,
                safeMessage,
            )
            emit(NodeOutput.State(AgentOrchestratorState.Error(safeMessage)))
            emit(NodeOutput.Result(NodeExecutionResult(error = safeMessage)))
            return@flow
        }

        val rawText = ReasoningBlockSplitter.split(accumulatedResponse.toString().trim()).answer
        val (question, generatedOptions) = parseClarificationJson(rawText)

        // The node's own answers win over the model's when the author wrote
        // any. The model still writes the question — only the choices are
        // pinned, which is the point: an author who needs a fixed set of
        // answers to branch on cannot have them re-invented each run.
        val configuredOptions = node.quickReplies
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }
        val options = configuredOptions ?: generatedOptions

        val request = ClarificationRequest(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            question = question,
            options = options,
            timeoutMs = node.clarificationTimeoutMs ?: DEFAULT_TIMEOUT_MS,
        )

        // Journal the gate as raised before the live wait, for the same reason
        // the approval gate does: an answer given inside the live window never
        // parks, and a park-only record would make that case invisible.
        recordTriggerHitlEvent(runId, TriggerHitlEvent.Raised(PendingInteractionKind.CLARIFICATION))
        emit(NodeOutput.State(AgentOrchestratorState.AwaitingClarification(request)))
        when (val outcome = clarificationRepository.requestAnswer(request)) {
            is ClarificationOutcome.Answered -> {
                recordTriggerHitlEvent(runId, TriggerHitlEvent.Resolved(TriggerHitlResolution.ANSWERED))
                emit(
                    NodeOutput.Result(
                        NodeExecutionResult(outputText = pairQuestionWithAnswer(question, outcome.answer)),
                    ),
                )
            }
            is ClarificationOutcome.TimedOut -> {
                if (runId != null && parkRun(runId, sessionId, question, options)) {
                    // Two-phase wait, second phase: the run parks on its
                    // durable pending record. No NodeOutput.Result on
                    // purpose — the engine stops the walk and the run record
                    // stays WAITING_CLARIFICATION.
                    recordTriggerHitlEvent(runId, TriggerHitlEvent.Parked)
                    emit(
                        NodeOutput.State(
                            AgentOrchestratorState.SuspendedInBackground(PendingInteractionKind.CLARIFICATION),
                        ),
                    )
                } else {
                    // Non-persisted runs (editor test runs) and storage
                    // failures keep the legacy default-answer fallback. The
                    // question never reached the user, so the gate is
                    // ABANDONED rather than answered.
                    recordTriggerHitlEvent(runId, TriggerHitlEvent.Resolved(TriggerHitlResolution.ABANDONED))
                    val defaultAnswer = request.options?.firstOrNull().orEmpty()
                    Timber.tag(TAG).w("Clarification timed out; using default answer: %s", defaultAnswer)
                    emit(
                        NodeOutput.Result(
                            NodeExecutionResult(outputText = pairQuestionWithAnswer(question, defaultAnswer)),
                        ),
                    )
                }
            }
        }
    }

    /**
     * Consumes the parked clarification record of a resumed run, one-shot.
     *
     * @param runId Id of the executing run, or `null` for non-persisted runs.
     * @return The recorded `(question, answer)` pair when an answer is present,
     *   or `null` when a fresh question must be asked (no record, wrong kind, or
     *   an unanswered record). The record is deleted on every hit so a stale
     *   unanswered record never lingers.
     */
    private suspend fun consumeParkedAnswer(runId: String?): Pair<String, String>? {
        if (runId == null) return null
        val parked = pendingInteractionRepository.getForRun(runId) ?: return null
        if (parked.kind != PendingInteractionKind.CLARIFICATION) return null
        pendingInteractionRepository.delete(runId)
        val answer = parked.answer ?: return null
        return parked.question.orEmpty() to answer
    }

    /**
     * Formats the clarification exchange as the node's downstream output.
     *
     * The node must forward BOTH the asked question and the user's answer, not
     * the bare answer: downstream nodes (and the `QUEUE_PROCESSOR` results list
     * that concatenates child outputs) otherwise lose all record of what was
     * asked, so an LLM node cannot reconstruct question/answer pairs. The `Q:` /
     * `A:` labels disambiguate the pair for downstream LLM prompts; they are
     * neutral context markers, not user-facing copy (the UI question shown to
     * the user comes from [ClarificationRequest.question], untouched here).
     *
     * @param question The question that was put to the user.
     * @param answer The user's answer (may be empty on the timeout-default path).
     * @return A two-line `Q: <question>\nA: <answer>` string.
     */
    private fun pairQuestionWithAnswer(question: String, answer: String): String = "Q: $question\nA: $answer"

    /**
     * Parks the run in its persistent waiting phase: persists the generated
     * question as a [PendingInteraction] and, when durable, posts the
     * "Agent needs your input" notification deep-linking back into the chat.
     *
     * @param runId Id of the persisted run being parked.
     * @param sessionId Id of the owning chat session.
     * @param question The generated clarifying question.
     * @param options Optional answer choices of the question.
     * @return `true` when the park is durable; `false` when the caller must
     *   fall back to the default answer.
     */
    private suspend fun parkRun(runId: String, sessionId: String, question: String, options: List<String>?): Boolean {
        val saved = pendingInteractionRepository.save(
            PendingInteraction(
                runId = runId,
                sessionId = sessionId,
                kind = PendingInteractionKind.CLARIFICATION,
                question = question,
                options = options,
                requestedAt = System.currentTimeMillis(),
            ),
        )
        if (saved) {
            clarificationNotifier.sendPersistentClarificationRequest(runId, sessionId, question)
        }
        return saved
    }

    /**
     * Parses [text] as `{ "question": "...", "options": [...] }`.
     *
     * Lenient by design — the local LLM may wrap the JSON in a `````json ... ````` fence
     * or prepend/append filler text. We first try a fenced block, then the raw string,
     * and finally fall back to "use everything as the question" if no JSON object can
     * be extracted. An empty or missing `options` array becomes `null`, signalling
     * free-form input to the UI.
     */
    private fun parseClarificationJson(text: String): Pair<String, List<String>?> {
        val candidates = buildList {
            val fenced = JSON_BLOCK_REGEX.find(text)?.groups?.get(1)?.value?.trim()
            if (!fenced.isNullOrEmpty()) add(fenced)
            val firstBrace = text.indexOf('{')
            val lastBrace = text.lastIndexOf('}')
            if (firstBrace in 0 until lastBrace) add(text.substring(firstBrace, lastBrace + 1))
        }
        for (candidate in candidates) {
            try {
                val json = JSONObject(candidate)
                val question = json.optString("question").takeIf { it.isNotBlank() } ?: continue
                val optionsArray = json.optJSONArray("options")
                val options = if (optionsArray != null && optionsArray.length() > 0) {
                    (0 until optionsArray.length()).map { optionsArray.getString(it) }
                } else {
                    null
                }
                return question to options
            } catch (e: JSONException) {
                Timber.tag(TAG).w(e, "Failed to parse clarification JSON candidate, trying next")
            }
        }
        Timber.tag(TAG).w("Could not extract JSON from LLM clarification output; using raw text as question")
        return text to null
    }

    private companion object {
        const val TAG = "ClarificationNode"
        const val DEFAULT_TIMEOUT_MS = 60_000L
        private val JSON_BLOCK_REGEX = """```(?:json)?\s*(\{.*?\})\s*```""".toRegex(RegexOption.DOT_MATCHES_ALL)
    }
}
