package app.knotwork.design.screens.about

/**
 * One acknowledgment entry surfaced on the About surface.
 *
 * @property name dependency display name (e.g. `"Jetpack Compose"`).
 * @property license SPDX-style license name (e.g. `"Apache 2.0"`).
 */
data class AcknowledgmentEntry(val name: String, val license: String)

/** Release channel selector rendered in the optional About software-update card. */
enum class AboutUpdateChannelOption {
    /** Signed versioned release tags. */
    STABLE,

    /** Rolling pre-release builds from `main`. */
    NIGHTLY,
}

/**
 * Data rendered in the optional software-update card on [AboutContent].
 *
 * Kept optional (`null` by default on [AboutViewState]) so design-system previews
 * and baseline snapshots without live update plumbing remain unchanged, while the
 * hosted app populates every label from localized Android resources.
 *
 * @property sectionTitle Card heading text.
 * @property statusText Primary status sentence shown in the card.
 * @property detailText Optional release notes or error summary.
 * @property channelLabel Label above the channel selector.
 * @property stableChannelLabel Segment label for Stable releases.
 * @property nightlyChannelLabel Segment label for Nightly pre-releases.
 * @property selectedChannel Currently selected channel option.
 * @property autoCheckLabel Toggle title for automatic update checks.
 * @property autoCheckDescription Toggle explanation below [autoCheckLabel].
 * @property autoCheckEnabled Current toggle state.
 * @property primaryActionLabel Primary CTA button text.
 * @property primaryActionEnabled Whether the primary button accepts clicks.
 * @property isActionInProgress Shows loading/progress chrome while true.
 * @property progressFraction Optional `0f..1f` download progress fraction.
 * @property releasePageActionLabel Optional secondary CTA to open GitHub Release notes.
 * @property mirrorProxyLabel Optional toggle title for China mirror acceleration.
 * @property mirrorProxyDescription Optional explanation for the mirror toggle.
 * @property mirrorProxyEnabled Current mirror acceleration toggle state.
 * @property mirrorProxyPrefix Current custom HTTPS mirror prefix input value.
 * @property mirrorProxyPlaceholder Placeholder showing the default mirror prefix.
 */
data class AboutUpdateCardState(
    val sectionTitle: String,
    val statusText: String,
    val detailText: String? = null,
    val channelLabel: String,
    val stableChannelLabel: String,
    val nightlyChannelLabel: String,
    val selectedChannel: AboutUpdateChannelOption,
    val autoCheckLabel: String,
    val autoCheckDescription: String,
    val autoCheckEnabled: Boolean,
    val primaryActionLabel: String,
    val primaryActionEnabled: Boolean = true,
    val isActionInProgress: Boolean = false,
    val progressFraction: Float? = null,
    val releasePageActionLabel: String? = null,
    val mirrorProxyLabel: String? = null,
    val mirrorProxyDescription: String? = null,
    val mirrorProxyEnabled: Boolean = false,
    val mirrorProxyPrefix: String = "",
    val mirrorProxyPlaceholder: String = "",
)

/** Browser download links for a build that uses manual APK installation. */
data class AboutDownloadLinks(
    val title: String,
    val explanation: String,
    val releasePageActionLabel: String,
    val mirrorActionLabel: String,
    val mirrorStatusText: String? = null,
)

/**
 * Top-level immutable input to `AboutContent`.
 *
 * @property appName brand text rendered under the logo.
 * @property tagline subtitle rendered below the brand.
 * @property versionLine e.g. `"Version 0.1.0"`.
 * @property buildLine e.g. `"Build 1 · debug"`.
 * @property commitSha shortened git SHA.
 * @property licenseName license display name (e.g. `"Apache 2.0"`).
 * @property acknowledgments list of library credits.
 * @property privacyBody paragraph summarising the privacy stance.
 * @property documentationSummary How many documents there are and how many
 *   read offline — the same line the Help row shows, so the two agree by
 *   construction. Empty renders no section at all.
 * @property updateCard Optional in-app update status and controls card.
 * @property downloadLinks Optional links for downloading updates in a browser.
 */
data class AboutViewState(
    val appName: String,
    val tagline: String,
    val versionLine: String,
    val buildLine: String,
    val commitSha: String,
    val licenseName: String,
    val acknowledgments: List<AcknowledgmentEntry>,
    val privacyBody: String,
    val documentationSummary: String = "",
    val updateCard: AboutUpdateCardState? = null,
    val downloadLinks: AboutDownloadLinks? = null,
)

/** One-shot callbacks consumed by `AboutContent`. */
class AboutCallbacks(
    val onBack: () -> Unit = {},
    val onOpenLicense: () -> Unit = {},
    val onOpenPrivacyPolicy: () -> Unit = {},
    val onOpenDocumentation: () -> Unit = {},
    val onSelectUpdateChannel: (AboutUpdateChannelOption) -> Unit = {},
    val onToggleAutoCheckUpdates: (Boolean) -> Unit = {},
    val onToggleMirrorProxy: (Boolean) -> Unit = {},
    val onMirrorProxyPrefixChange: (String) -> Unit = {},
    val onTriggerUpdateAction: () -> Unit = {},
    val onOpenUpdateReleasePage: () -> Unit = {},
    val onOpenUpdateMirror: () -> Unit = {},
)

/** Convenience factory returning a no-op callback bundle. */
fun noopAboutCallbacks(): AboutCallbacks = AboutCallbacks()

/** Localised string bundle threaded into `AboutContent`. */
data class AboutStrings(
    val title: String = "About",
    val backCd: String = "Back",
    val sectionVersion: String = "VERSION",
    val sectionLicense: String = "LICENSE",
    val sectionAcknowledgments: String = "ACKNOWLEDGMENTS",
    val sectionPrivacy: String = "PRIVACY",
    val licenseCta: String = "Open license text",
    val privacyCta: String = "Read privacy policy",
    val sectionDocumentation: String = "DOCUMENTATION",
    val documentationBody: String = "Troubleshooting, FAQ and the guides.",
    val documentationCta: String = "Help",
)
