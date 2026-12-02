package app.knotwork.android.domain.presetl10n

import app.knotwork.android.domain.models.NodeModel
import app.knotwork.android.domain.models.NodeType
import app.knotwork.android.domain.models.PipelinePreset
import app.knotwork.android.domain.models.PromptPreset
import app.knotwork.android.domain.models.Skill
import org.json.JSONException
import org.json.JSONObject

/**
 * One text of a bundled preset in another language, with the English it
 * translates.
 *
 * The English travels with the translation so a translation is applied only to
 * the text it was written for: when a preset's English changes and its
 * translation does not, the preset shows its new English rather than a
 * translation of the old one.
 *
 * @property source The English text, exactly as the bundled preset carries it.
 * @property text The same text in the other language.
 */
data class TranslatedText(val source: String, val text: String)

/**
 * The texts of one bundled pipeline preset in another language.
 *
 * @property name The preset's name; a pipeline made from it is named so.
 * @property description The preset's description in the gallery.
 * @property nodeLabels Node titles by node id. A node's title is shown on the
 *   canvas, in the editor and in a run's console.
 * @property nodePrompts Optional node prompt translations by node id. Applied
 *   to matching `systemPrompt`/`conditionPrompt` fields and their mirrored
 *   `configJson` entries when present.
 * @property samplePrompts The starter prompts a new chat offers. They are the
 *   user's words to the agent, so they are translated (decisions §113, R2).
 */
data class PipelinePresetTranslation(
    val name: TranslatedText? = null,
    val description: TranslatedText? = null,
    val nodeLabels: Map<String, TranslatedText> = emptyMap(),
    val nodePrompts: Map<String, TranslatedText> = emptyMap(),
    val samplePrompts: List<TranslatedText> = emptyList(),
)

/**
 * The texts of one bundled prompt template in another language.
 *
 * @property name The template's name in the library and the picker.
 * @property description The template's description.
 * @property tags The template's tags, which the picker offers as filters.
 * @property systemPrompt Optional localized system prompt text; when omitted,
 *   the bundled English prompt is kept.
 */
data class PromptPresetTranslation(
    val name: TranslatedText? = null,
    val description: TranslatedText? = null,
    val tags: List<TranslatedText> = emptyList(),
    val systemPrompt: TranslatedText? = null,
)

/**
 * The texts of one bundled skill in another language.
 *
 * @property name The skill's display name in the skill library and picker.
 * @property description The skill's short description.
 * @property instruction Optional localized system instruction for the skill.
 */
data class SkillTranslation(
    val name: TranslatedText? = null,
    val description: TranslatedText? = null,
    val instruction: TranslatedText? = null,
)

/**
 * Localized fallback/default prompts used outside bundled preset files:
 * the global Settings system-prompt prefix and per-[NodeType] initial prompts
 * for newly created nodes in the pipeline editor.
 *
 * @property systemPromptPrefix Optional translation of `DefaultPrompts.SYSTEM_PROMPT_PREFIX`.
 * @property nodePrompts Optional translations keyed by [NodeType.name].
 */
data class DefaultPromptTranslations(
    val systemPromptPrefix: TranslatedText? = null,
    val nodePrompts: Map<String, TranslatedText> = emptyMap(),
)

/**
 * The bundled presets', skills', and default prompts' texts in one interface
 * language.
 *
 * Bundled assets are written in English; localized texts — names, descriptions,
 * node titles, starter prompts, tags, optional prompt bodies, skills, and
 * default prompts — come from a single translation file kept beside them
 * (`assets/presets/l10n/<language>.json`) and are applied as they are read.
 *
 * @property pipelines Pipeline preset translations by preset id.
 * @property prompts Prompt template translations by template id.
 * @property skills Optional bundled skill translations by skill id.
 * @property defaults Optional global and per-node-type default prompt translations.
 */
data class PresetTranslations(
    val pipelines: Map<String, PipelinePresetTranslation> = emptyMap(),
    val prompts: Map<String, PromptPresetTranslation> = emptyMap(),
    val skills: Map<String, SkillTranslation> = emptyMap(),
    val defaults: DefaultPromptTranslations = DefaultPromptTranslations(),
) {

    /**
     * Returns [preset] with its translated texts.
     *
     * Each text is replaced only when its English is the one the translation was
     * written for; any other text, and every user preset, is returned as it is.
     * A node's title and optional prompt are updated in both [NodeModel] fields
     * and [NodeModel.configJson] so runtime execution, editor display, and
     * exports never disagree.
     *
     * @param preset A preset as the catalogue read it.
     * @return The preset in this language, or [preset] itself when nothing applies.
     */
    fun translate(preset: PipelinePreset): PipelinePreset {
        val translation = pipelines[preset.id]?.takeIf { preset.isBundled } ?: return preset
        val graph = preset.graph
        val samplePrompts = translation.samplePrompts.associate { it.source to it.text }
        return preset.copy(
            name = translation.name.applyTo(preset.name),
            description = translation.description.applyTo(preset.description),
            graph = graph.copy(
                name = translation.name.applyTo(graph.name),
                nodes = graph.nodes.map { node ->
                    node.retitled(translation.nodeLabels[node.id])
                        .reprompted(translation.nodePrompts[node.id])
                },
                samplePrompts = graph.samplePrompts.map { prompt ->
                    samplePrompts[prompt.title]?.let { prompt.copy(title = it) } ?: prompt
                },
            ),
        )
    }

    /**
     * Returns [preset] with its translated texts, including an optional
     * localized [PromptPreset.systemPrompt].
     *
     * @param preset A template as the catalogue read it.
     * @return The template in this language, or [preset] itself when nothing applies.
     */
    fun translate(preset: PromptPreset): PromptPreset {
        val translation = prompts[preset.id]?.takeIf { preset.isBundled } ?: return preset
        val tags = translation.tags.associate { it.source to it.text }
        return preset.copy(
            name = translation.name.applyTo(preset.name),
            description = translation.description.applyTo(preset.description),
            tags = preset.tags.map { tags[it] ?: it },
            systemPrompt = translation.systemPrompt.applyTo(preset.systemPrompt),
        )
    }

    /**
     * Returns [skill] with its translated texts when it is bundled and covered.
     * User-authored skills (`!skill.isBundled`) are always returned untouched.
     *
     * @param skill A skill row from the repository.
     * @return The skill in this language, or [skill] itself when nothing applies.
     */
    fun translate(skill: Skill): Skill {
        val translation = skills[skill.id]?.takeIf { skill.isBundled } ?: return skill
        return skill.copy(
            name = translation.name.applyTo(skill.name),
            description = translation.description.applyTo(skill.description),
            instruction = translation.instruction.applyTo(skill.instruction),
        )
    }

    /**
     * Translates the global system-prompt prefix when its English matches.
     *
     * @param english The canonical English `DefaultPrompts.SYSTEM_PROMPT_PREFIX`.
     * @return The localized prefix, or [english] when not translated.
     */
    fun translateSystemPromptPrefix(english: String): String = defaults.systemPromptPrefix.applyTo(english)

    /**
     * Translates a newly-created node's default prompt for [nodeType] when its
     * English matches.
     *
     * @param nodeType The node type being instantiated.
     * @param english The canonical English default prompt, or `null` when none exists.
     * @return The localized default prompt, or [english] when not translated.
     */
    fun translateDefaultNodePrompt(nodeType: NodeType, english: String?): String? =
        english?.let { defaults.nodePrompts[nodeType.name].applyTo(it) }

    /** Constants and configJson rewrite helpers. */
    companion object {
        /** No translation: every preset is shown as it is written, in English. */
        val NONE: PresetTranslations = PresetTranslations()

        /** The `configJson` member holding the title the editor shows. */
        private const val TITLE_KEY = "title"

        /** `configJson` members that mirror a node's prompt or condition expression. */
        private val CONFIG_PROMPT_KEYS = listOf(
            "systemPrompt",
            "customPrompt",
            "classifierPrompt",
            "planningPrompt",
            "questionTemplate",
            "expression",
        )

        /**
         * Returns [configJson] with any prompt member matching [source] replaced
         * by [replacement]; unchanged when none match or when [configJson] is not
         * valid JSON.
         */
        fun rewriteNodeConfigPrompt(configJson: String, source: String, replacement: String): String = try {
            val config = JSONObject(configJson)
            var changed = false
            for (key in CONFIG_PROMPT_KEYS) {
                if (config.has(key) && config.optString(key) == source) {
                    config.put(key, replacement)
                    changed = true
                }
            }
            if (changed) config.toString() else configJson
        } catch (_: JSONException) {
            configJson
        }

        private fun TranslatedText?.applyTo(current: String): String =
            if (this != null && source == current) text else current

        /**
         * This node with [translation]'s title, when the node carries the
         * English it was written for; the node itself otherwise.
         */
        private fun NodeModel.retitled(translation: TranslatedText?): NodeModel {
            if (translation == null || label != translation.source) return this
            return copy(label = translation.text, configJson = configJson?.let { retitle(it, translation) })
        }

        /**
         * This node with [translation]'s prompt text when either `systemPrompt`
         * or `conditionPrompt` matches the English source; the node itself otherwise.
         */
        private fun NodeModel.reprompted(translation: TranslatedText?): NodeModel {
            if (translation == null) return this
            val matchesSystem = systemPrompt == translation.source
            val matchesCondition = conditionPrompt == translation.source
            if (!matchesSystem && !matchesCondition) return this
            return copy(
                systemPrompt = if (matchesSystem) translation.text else systemPrompt,
                conditionPrompt = if (matchesCondition) translation.text else conditionPrompt,
                configJson = configJson?.let { rewriteNodeConfigPrompt(it, translation.source, translation.text) },
            )
        }

        /**
         * [configJson] with its title translated when it holds the same English;
         * unchanged when it does not, or when it cannot be read — the editor then
         * reads it as it would have.
         */
        private fun retitle(configJson: String, translation: TranslatedText): String = try {
            val config = JSONObject(configJson)
            if (config.optString(TITLE_KEY) == translation.source) {
                config.put(TITLE_KEY, translation.text).toString()
            } else {
                configJson
            }
        } catch (_: JSONException) {
            configJson
        }
    }
}
