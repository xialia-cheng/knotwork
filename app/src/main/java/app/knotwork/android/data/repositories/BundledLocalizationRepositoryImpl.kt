package app.knotwork.android.data.repositories

import app.knotwork.android.domain.constants.DefaultPrompts
import app.knotwork.android.domain.models.NodeType
import app.knotwork.android.domain.repositories.AppLanguageRepository
import app.knotwork.android.domain.repositories.BundledLocalizationRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [BundledLocalizationRepository] backed by [AppLanguageRepository] and
 * [BundledPresetTranslations] (`assets/presets/l10n/<language>.json`).
 *
 * @property appLanguage Observes the active interface language tag.
 * @property translations Cached reader for bundled preset translation assets.
 */
@Singleton
class BundledLocalizationRepositoryImpl @Inject constructor(
    private val appLanguage: AppLanguageRepository,
    private val translations: BundledPresetTranslations,
) : BundledLocalizationRepository {

    override fun observeSystemPromptPrefixDefault(): Flow<String> = appLanguage.interfaceLanguage.map { language ->
        translations.forLanguage(language).translateSystemPromptPrefix(DefaultPrompts.SYSTEM_PROMPT_PREFIX)
    }

    override suspend fun systemPromptPrefixDefault(): String {
        val language = appLanguage.interfaceLanguage.value
        return translations.forLanguage(language).translateSystemPromptPrefix(DefaultPrompts.SYSTEM_PROMPT_PREFIX)
    }

    override suspend fun isUntouchedDefaultSystemPromptPrefix(value: String): Boolean {
        if (value == DefaultPrompts.SYSTEM_PROMPT_PREFIX) return true
        val languages = (appLanguage.supportedLanguages() + appLanguage.interfaceLanguage.value).distinct()
        return languages.any { lang ->
            val translated = translations.forLanguage(lang)
                .translateSystemPromptPrefix(DefaultPrompts.SYSTEM_PROMPT_PREFIX)
            value == translated
        }
    }

    override suspend fun defaultPromptForNodeType(type: NodeType): String? {
        val english = DefaultPrompts.getDefaultPromptForNodeType(type) ?: return null
        val language = appLanguage.interfaceLanguage.value
        return translations.forLanguage(language).translateDefaultNodePrompt(type, english)
    }

    override suspend fun nodePromptMigrationMap(): Map<String, String> {
        val language = appLanguage.interfaceLanguage.value
        val bundle = translations.forLanguage(language)
        return buildMap {
            bundle.defaults.nodePrompts.values.forEach { entry ->
                if (entry.source != entry.text) put(entry.source, entry.text)
            }
            bundle.pipelines.values.forEach { pipeline ->
                pipeline.nodePrompts.values.forEach { entry ->
                    if (entry.source != entry.text) put(entry.source, entry.text)
                }
            }
        }
    }
}
