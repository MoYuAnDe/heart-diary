// Synthetic certificate identifiers are scoped to tests, never runtime defaults.
process.env.HEART_DIARY_ANDROID_SIGNER_SHA256 ??= '1'.repeat(64);
process.env.HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256 ??= '2'.repeat(64);
