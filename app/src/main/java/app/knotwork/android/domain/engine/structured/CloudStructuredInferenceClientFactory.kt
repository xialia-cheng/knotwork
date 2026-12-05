package app.knotwork.android.domain.engine.structured

import app.knotwork.android.domain.engine.AutoProvider
import app.knotwork.android.domain.models.CloudProvider

/**
 * Domain-level factory that builds a cloud-backed [StructuredInferenceClient]
 * for the [StructuredOutputGate].
 *
 * It is the cloud counterpart of the local
 * [EngineStructuredInferenceClient]: structured-output consumers
 * (INTENT_ROUTER / DECOMPOSITION / EVALUATION / IF_CONDITION / TOOL / SUMMARY /
 * CLARIFICATION / OUTPUT) pick the cloud path when their node carries a
 * [CloudProvider] (or `"auto"`), and fall back to the local engine otherwise.
 *
 * The concrete implementation lives in the data layer (`KoogStructuredInference
 * ClientFactory`) and bridges to the Koog cloud client (retry-wrapped). Keeping
 * this seam in domain lets the consumers stay free of `data.*` / Koog imports.
 */
fun interface CloudStructuredInferenceClientFactory {

    /**
     * Builds a cloud structured-inference client for [provider].
     *
     * @param provider The cloud provider the node selected.
     * @param onToken Invoked with each streamed token so the executor can keep
     *   showing a live "Thinking" state, mirroring the local client's hook.
     * @return The client, or `null` when the provider has no configured
     *   credentials (the caller then surfaces an error or falls back).
     */
    suspend fun create(provider: CloudProvider, onToken: suspend (String) -> Unit): StructuredInferenceClient?

    /**
     * Resolves [providerId] — supporting both explicit ids (`"deepseek"`, `"openai"`, …)
     * and the `"auto"` sentinel ([CloudProvider.AUTO_KEY], trying [AutoProvider.ORDER] in
     * priority order) — and returns the resolved `(provider, client)` pair, or `null`
     * when blank, unknown, or unavailable.
     */
    suspend fun createForConfig(
        providerId: String?,
        onToken: suspend (String) -> Unit = {},
    ): Pair<CloudProvider, StructuredInferenceClient>? {
        val trimmed = providerId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.equals(CloudProvider.AUTO_KEY, ignoreCase = true)) {
            for (candidate in AutoProvider.ORDER) {
                val client = create(candidate, onToken)
                if (client != null) return candidate to client
            }
            return null
        }
        val provider = CloudProvider.fromId(trimmed) ?: return null
        val client = create(provider, onToken) ?: return null
        return provider to client
    }
}
