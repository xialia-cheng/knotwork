package app.knotwork.android.domain.models

/** Failure categories surfaced by app-update checking, verification, and installation. */
enum class AppUpdateFailure {
    /** Remote GitHub endpoint or download host could not be reached. */
    NETWORK_ERROR,

    /** Manifest JSON was malformed, unsigned by digest, or pointed to an unsafe URL. */
    INVALID_MANIFEST,

    /** Downloaded APK SHA-256 digest did not match the published checksum. */
    CHECKSUM_MISMATCH,

    /** Remote build applicationId differed from the installed package ID. */
    INCOMPATIBLE_PACKAGE,

    /** App cache storage could not stage or finalize the update APK. */
    STORAGE_ERROR,

    /** System setting to allow installs from this source has not been granted yet. */
    INSTALL_PERMISSION_REQUIRED,

    /** Android package installer intent failed to open. */
    INSTALL_LAUNCH_FAILED,
}
