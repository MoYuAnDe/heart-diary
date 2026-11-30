# Working on Heart Diary

## Scope

This is the self-hosted community source for one two-member diary instance. Android uses Kotlin and Jetpack Compose; the backend uses Node.js 24 and SQLite. The browser application is an administrator console, not a full diary client.

Read README.md and the relevant document under docs/ before changing deployment or release behavior. Prefer small changes that reuse existing validation, storage and authentication paths.

## Invariants

- Member display names come from profiles. The stable role IDs `peng` and `ping` are persisted identities: do not rename them or migrate ownership merely to change labels.
- Never include instance data, diary content, personal photos, location histories, credentials, signing stores or private endpoints in commits or fixtures. Use clearly synthetic fixtures.
- New installations must start empty with independently generated credentials. Initialization must refuse to overwrite existing data or partially prepared state.
- Preserve device binding, administrator CSRF and cookie protections, revision checks, idempotent operations, media validation and data-generation checks.
- Updates require the configured package name, HTTPS origin, signing certificate and content hashes. Do not disable these checks to make a test or deployment pass.
- Do not modify a live deployment as part of routine development. Test against disposable instances.

## Verification

Run the focused backend or Android checks for the changed behavior. Report which checks actually ran, which were skipped and why. A syntax check does not demonstrate a successful Docker startup or Android build. Documentation changes need working paths and commands, not a separate evidence framework.

Keep third-party notices with the assets or data they describe. The source-code MIT license does not replace map-data or dependency licenses.
