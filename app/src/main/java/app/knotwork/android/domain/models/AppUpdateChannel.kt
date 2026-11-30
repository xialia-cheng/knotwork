package app.knotwork.android.domain.models

/**
 * Release tracks checked by the in-app updater.
 *
 * @property wireName Wire identifier stored in `update-manifest.json` and
 *   DataStore preferences (`"stable"` / `"nightly"`).
 */
enum class AppUpdateChannel(val wireName: String) {
    /** Signed versioned tags published from formal releases. */
    STABLE("stable"),

    /** Rolling pre-release FOSS APK built on every push to `main`. */
    NIGHTLY("nightly"),
    ;

    /** Factory and defaults for [AppUpdateChannel]. */
    companion object {
        /** Resolves [raw] into a known channel, falling back to [fallback]. */
        fun fromWireName(raw: String?, fallback: AppUpdateChannel = STABLE): AppUpdateChannel =
            entries.firstOrNull { it.wireName.equals(raw, ignoreCase = true) } ?: fallback

        /** Default channel for a freshly installed build (`NIGHTLY` for debug, `STABLE` otherwise). */
        fun defaultForBuild(isDebugBuild: Boolean): AppUpdateChannel = if (isDebugBuild) NIGHTLY else STABLE
    }
}
