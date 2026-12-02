package app.knotwork.android.data.repositories

import app.knotwork.android.data.local.TagsCsv
import app.knotwork.android.data.local.dao.SkillDao
import app.knotwork.android.data.local.models.SkillEntity
import app.knotwork.android.domain.models.Skill
import app.knotwork.android.domain.presetl10n.PresetTranslations
import app.knotwork.android.domain.repositories.AppLanguageRepository
import app.knotwork.android.domain.repositories.SkillRepository
import app.knotwork.android.domain.services.DefaultNames
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject

/**
 * Room-backed [SkillRepository]. Both bundled and user skills live in the
 * `skills` table; the bundled set is materialised on launch by
 * [seedBundledSkills], which upserts each bundled skill by its stable id (so
 * repeated launches never duplicate it and never touch user rows).
 *
 * Bundled skills are read-only and localized on read in the active interface
 * language via [BundledPresetTranslations]; user skills are always returned
 * verbatim.
 *
 * The tool restriction round-trips through [SkillEntity.toolAllowlistCsv]
 * with the null-vs-empty distinction preserved:
 * - domain `null` (all tools) ↔ column `null`,
 * - domain `[]` (no tools) ↔ column `""`,
 * - domain `[a, b]` ↔ column `"a,b"`.
 *
 * A duplicate is named with [DefaultNames.copyOf], in the interface language.
 */
class SkillRepositoryImpl private constructor(
    private val dao: SkillDao,
    private val bundledSkillSource: BundledSkillSource,
    private val defaultNames: DefaultNames,
    private val appLanguage: AppLanguageRepository,
    private val loadTranslations: suspend (String) -> PresetTranslations,
) : SkillRepository {

    /** Production constructor with Hilt-provided language and bundled translation reader. */
    @Inject
    constructor(
        dao: SkillDao,
        bundledSkillSource: BundledSkillSource,
        defaultNames: DefaultNames,
        appLanguage: AppLanguageRepository,
        translations: BundledPresetTranslations,
    ) : this(
        dao = dao,
        bundledSkillSource = bundledSkillSource,
        defaultNames = defaultNames,
        appLanguage = appLanguage,
        loadTranslations = translations::forLanguage,
    )

    /** Test-friendly constructor without preset localization (keeps English bundled skills). */
    internal constructor(
        dao: SkillDao,
        bundledSkillSource: BundledSkillSource,
        defaultNames: DefaultNames,
    ) : this(
        dao = dao,
        bundledSkillSource = bundledSkillSource,
        defaultNames = defaultNames,
        appLanguage = ENGLISH_ONLY_LANGUAGE,
        loadTranslations = { PresetTranslations.NONE },
    )

    override fun getBundledSkills(): Flow<List<Skill>> = combine(
        dao.getBundled(),
        activeTranslationsFlow(),
    ) { rows, bundle -> rows.map { bundle.translate(it.toDomainModel()) } }

    override fun getUserSkills(): Flow<List<Skill>> = dao.getUser().map { rows -> rows.map { it.toDomainModel() } }

    override fun getAllSkills(): Flow<List<Skill>> = combine(
        dao.getAll(),
        activeTranslationsFlow(),
    ) { rows, bundle -> rows.map { bundle.translate(it.toDomainModel()) } }

    override suspend fun getSkillById(id: String): Skill? {
        val skill = dao.getById(id)?.toDomainModel() ?: return null
        if (!skill.isBundled) return skill
        return loadTranslations(appLanguage.interfaceLanguage.value).translate(skill)
    }

    override suspend fun saveUserSkill(skill: Skill) {
        require(!skill.isBundled) { "Bundled skills are read-only and cannot be saved as user skills" }
        val now = System.currentTimeMillis()
        // Preserve createdAt on edit (the caller passes the loaded value); stamp
        // it on first save (createdAt == 0). updatedAt always advances.
        val createdAt = if (skill.createdAt > 0L) skill.createdAt else now
        dao.upsert(skill.copy(createdAt = createdAt, updatedAt = now, isBundled = false).toEntity())
    }

    override suspend fun deleteUserSkill(id: String) {
        // The DAO query carries an `isBundled = 0` guard, so this is a no-op for
        // a bundled id even if one slips through.
        dao.deleteUserById(id)
    }

    override suspend fun duplicateSkill(sourceId: String): Skill? {
        val source = getSkillById(sourceId) ?: return null
        val now = System.currentTimeMillis()
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = defaultNames.copyOf(source.name),
            isBundled = false,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsert(copy.toEntity())
        return copy
    }

    override suspend fun seedBundledSkills() {
        bundledSkillSource.load().forEach { skill ->
            // Upsert by stable id ⇒ idempotent across launches; force the
            // bundled flag regardless of the asset's value.
            dao.upsert(skill.copy(isBundled = true).toEntity())
        }
    }

    private fun activeTranslationsFlow(): Flow<PresetTranslations> =
        appLanguage.interfaceLanguage.map { language -> loadTranslations(language) }

    /** Maps a domain [Skill] to its Room row, encoding the tool allowlist. */
    private fun Skill.toEntity(): SkillEntity = SkillEntity(
        id = id,
        name = name,
        description = description,
        instruction = instruction,
        toolAllowlistCsv = toolAllowlist?.let { TagsCsv.encode(it) },
        contextConfig = contextConfig,
        isBundled = isBundled,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    /** Maps a Room row to the domain [Skill], decoding the tool allowlist. */
    private fun SkillEntity.toDomainModel(): Skill = Skill(
        id = id,
        name = name,
        description = description,
        instruction = instruction,
        toolAllowlist = toolAllowlistCsv?.let { TagsCsv.decode(it) },
        contextConfig = contextConfig,
        isBundled = isBundled,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private companion object {
        val ENGLISH_ONLY_LANGUAGE: AppLanguageRepository = object : AppLanguageRepository {
            override val selectedLanguage = MutableStateFlow<String?>(null)
            override val interfaceLanguage = MutableStateFlow("en")
            override fun supportedLanguages(): List<String> = listOf("en")
            override fun select(languageTag: String?) = Unit
        }
    }
}
