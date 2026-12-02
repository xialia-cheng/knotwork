package app.knotwork.android.domain.repositories

import app.knotwork.android.domain.constants.DefaultPrompts
import app.knotwork.android.domain.models.NodeType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Domain gateway for localized default prompts and upgrade-migration maps backed
 * by `assets/presets/l10n/<language>.json`.
 *
 * Keeps `domain` and `presentation` callers completely decoupled from asset I/O
 * and from hardcoded per-language branches.
 */
interface BundledLocalizationRepository {

    /**
     * Observes the localized default for the global system-prompt prefix,
     * updating whenever the active interface language changes.
     */
    fun observeSystemPromptPrefixDefault(): Flow<String>

    /** Returns the localized default global system-prompt prefix for the current language. */
    suspend fun systemPromptPrefixDefault(): String

    /**
     * Returns `true` when [value] matches either the canonical English default
     * prefix or any supported language's untouched default prefix, meaning the
     * user has not customized it.
     */
    suspend fun isUntouchedDefaultSystemPromptPrefix(value: String): Boolean

    /**
     * Returns the localized initial prompt for a newly created node of [type]
     * in the current interface language, or `null` for node types without one.
     */
    suspend fun defaultPromptForNodeType(type: NodeType): String?

    /**
     * Returns an exact `english -> localized` map covering all bundled pipeline
     * node prompts and default node prompts for the current interface language.
     * Empty when the active language is English or provides no prompt translations.
     */
    suspend fun nodePromptMigrationMap(): Map<String, String>

    /** Default no-op implementation returning canonical English defaults. */
    companion object {
        /** Fallback used by unit tests that do not exercise preset localization. */
        val NO_OP: BundledLocalizationRepository = object : BundledLocalizationRepository {
            override fun observeSystemPromptPrefixDefault(): Flow<String> =
                flowOf(DefaultPrompts.SYSTEM_PROMPT_PREFIX)

            override suspend fun systemPromptPrefixDefault(): String = DefaultPrompts.SYSTEM_PROMPT_PREFIX

            override suspend fun isUntouchedDefaultSystemPromptPrefix(value: String): Boolean =
                value == DefaultPrompts.SYSTEM_PROMPT_PREFIX

            override suspend fun defaultPromptForNodeType(type: NodeType): String? =
                DefaultPrompts.getDefaultPromptForNodeType(type)

            override suspend fun nodePromptMigrationMap(): Map<String, String> = emptyMap()
        }
    }
}
