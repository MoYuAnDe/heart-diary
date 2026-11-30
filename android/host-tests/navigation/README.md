# Navigation host regressions

This harness compiles the production `PageNavigation`, `DiaryPage`, `StoryReading`,
`FeatureListReturn`, and `EditorSaveReturn` sources. The engine is an explicit
in-memory port for scoped navigation cache and draft selection; it does not claim
to test Room, encryption, authentication, media imports, or Android rendering.

The cases exercise transition ordering and cancellation, persistence failures,
account replacement during suspended background capture, exact return targets,
new-versus-existing editor provenance after ACK and recreation, closing versus
saving, retry after a capture failure, tab reselection, and the unchanged exact
save-receipt gate.

Run from the repository root with your local compiler dependencies:

```sh
python3 android/tools/test-page-navigation.py --gradle-lib /path/to/gradle-8.12/lib --out /path/to/scratch/navigation-host
```

The command stores compiler output, test output, and source SHA-256 values in the
requested output directory. It starts no Gradle process and downloads nothing.

The central-create and calendar-date UI actions additionally need the real
Activity regression: choose a past calendar day, use the central plus and check
today; cancel, use the calendar's explicit dated action and check that chosen day.
