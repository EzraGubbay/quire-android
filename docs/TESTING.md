# Testing

## Pyramid

| Layer | Where | Tools | Run |
|---|---|---|---|
| Unit (JVM) | `app/src/test/` | JUnit; Turbine, Robolectric, Roborazzi as stories add them | `./gradlew testDebugUnitTest` (one class: `--tests '*Name*'`) |
| Screenshot | `app/src/test/` | Roborazzi (E2-S4) | `./gradlew verifyRoborazziDebug` / `recordRoborazziDebug` |
| Instrumented / e2e | `app/src/androidTest/` | Compose UI test + `MockWebServer` on an emulator (API 34) | `./gradlew connectedDebugAndroidTest` |

Most logic belongs in unit tests; instrumented tests cover UI journeys end to end against fake servers. Tests are
written first (see `AGENTS.md`).

## JVM unit tests and coroutines

- DataStore, `stateIn` flows and ViewModel collectors in JVM tests run on the `runTest` scheduler (`backgroundScope`, or a
  scope on `StandardTestDispatcher(testScheduler)`), never on `Dispatchers.IO`/`Default`.
- Never wait unbounded (`runBlocking { flow.first { ... } }`). Use `runTest(timeout = 30.seconds)` so a lost emission
  fails fast with a coroutine dump instead of hanging CI (#180, #139).
- Exception: a test that blocks its thread on `MockWebServer.takeRequest` against a real-time debounce may keep the
  store on a real dispatcher (a store on the test scheduler would deadlock), but still runs in
  `runTest(timeout = ...)`.
- Robolectric runs a plain `android.app.Application` (`robolectric.properties`). A test that needs the real app opts in
  with `@Config(application = QuireApplication::class)`.

## Screenshot tests (Roborazzi)

`DesignSystemScreenshotTest` scans every `@Preview` under `core/designsystem` (the component kit through
`@QuirePreviews`: light, dark, RTL (`he`), large font; plus the palette and type specimens in light and dark) with
ComposablePreviewScanner and compares each render with a golden in `app/src/test/screenshots/`.

- Verify: `./gradlew verifyRoborazziDebug` fails on a visual diff (diff images land in `app/build/outputs/roborazzi/`).
  `gradle.properties` sets `roborazzi.test.verify=true`, so plain `./gradlew testDebugUnitTest` (the CI `unit-tests`
  job) verifies too, with no workflow change.
- Record / regenerate: `./gradlew recordRoborazziDebug`, then review and commit the changed PNGs. Do this only for an
  intentional visual change.
- Determinism: fixed device qualifiers (`w411dp-h891dp-xxhdpi`), `sdk=35`, bundled fonts, native graphics mode, and a
  1% diff tolerance so goldens recorded on macOS pass on Linux CI.
- A new `@Preview` in `core/designsystem` is picked up automatically; record its golden in the same PR.

## Naming

- Classes: `<Subject>Test` (e.g. `MainActivitySmokeTest`, `MockWebServerRuleTest`).
- Methods: lowerCamelCase sentences describing behaviour (`servesFixtureBodyFromAssets`).
- Shared instrumented infrastructure lives in `app/src/androidTest/java/com/ezragubbay/quire/testing/`.

## Test tags

UI tests find nodes by test tag, never by display text. Tags are kebab-case (`app-root`, `course-list`,
`file-row-<id>`), set with `Modifier.testTag(...)`, and query with `onNodeWithTag`. Each epic's tag contract is
listed in `docs/e2e/` (one file per epic, `E<n>.md`).

## Instrumented harness

- `QuireTestRunner` is the `testInstrumentationRunner`; it runs the suite in `HiltTestApplication`.
- `MockWebServerRule` starts a `MockWebServer` per test and serves fixtures from
  `app/src/androidTest/assets/fixtures/`; `baseUrl` is what the app under test should call. See the next section.
- Animations are disabled through `testOptions { animationsDisabled = true }`.
- Every test runs in its own process under AndroidX Test Orchestrator with `clearPackageData`, so the app's storage
  (Room, DataStore, WorkManager, cache and files dirs) is wiped after each test. A test must set up all the state it
  needs and can never rely on what an earlier test left behind.
- A debug-only network security config permits cleartext to `localhost`/`127.0.0.1` so the app can reach the mock server.
- Contract-shaped fixtures for network unit tests live in `app/src/test/resources/contract/mobile-v1/` (vendored; never
  hand-edit; refresh with `scripts/sync-contract.sh <quire-ref>`).

## Mock server: routes first, queue for sequence

- Routes answer by method and path, however often and in whatever order the app asks: `serveFixture(path, name, code,
  method)` and `serveResponse(path, method) { MockResponse }`.
  - A route matches the end of the path, with the query string ignored. The longest path wins.
  - `method = null` matches any method. Routes are sticky until replaced.
  - To replace a route, use the same method key. When a `null` route and a `"GET"` route both match a path, the
    exact-method (`"GET"`) route wins, whatever order they were registered in.
- Shared helpers in `testing/CourseFixtures.kt`: `serveCourses()`, `serveCourseBundle(slug, files, notes)`,
  `serveCourseNotFound(slug)`.
- `answerSessionCheckOutOfBand = true` routes the launch `GET /me` (any method) to `me.json`.
- The queue (`enqueueFixture`, `enqueueNdjsonFixture`, `enqueuePdfFixture`, `enqueuePdfRange`, `enqueueNotModified`)
  is only for responses whose order matters: content 200/304/206, chat streams, upload POST and poll. Enqueue before
  you trigger the request.
- Unmatched requests (no route, empty queue) are answered 500 at once, and the test fails at teardown listing each
  `METHOD /path`. `failOnUnmatched = false` is the documented, commented escape hatch for background noise the journey
  cannot control.
- Assertions: `awaitRequest(pathSuffix)` for a specific request, `awaitServed(path, times)` before swapping a route,
  and `takeRequest()` only where order is the point.
- Background work. Sync and Upload journeys install the WorkManager test driver (`WorkManagerTestInitHelper` with a
  `SynchronousExecutor` and the delegating worker factory). Periodic sync runs only on `setAllConstraintsMet` +
  `setPeriodDelayMet`. A pinned course's auto-download, and an upload, run only on `setAllConstraintsMet`, so nothing
  fires on a real interval or network event. `ReaderJourneyTest` instead initialises the real WorkManager with only
  the download worker factory (no `SyncWorkerFactory`), so it runs no sync work.
- Runtime permissions. `POST_NOTIFICATIONS` is requested on the first pin and on the first upload or share. Journeys
  that pin or upload grant it with `GrantPermissionRule` so the system dialog never covers the app. `PushJourneyTest`
  grants it too.
- `PushJourneyTest` replaces the rule's dispatcher with its own by-path one: the rule's routes, queue and stray-request
  check never run there (strict mode is effectively off), and an unknown path answers 404.

## Epic e2e specs and `@Ignore`

An epic's e2e journey is written before its stories as instrumented tests marked `@Ignore("QMOB-E<n>")`. A story
removes the `@Ignore` from the cases it satisfies. A PR into `main` fails while any `@Ignore("QMOB` remains.

## Running

- Local: start an API 34 emulator (or device), then `./gradlew connectedDebugAndroidTest`. Without one, compile with
  `./gradlew compileDebugAndroidTestKotlin` and dispatch the CI run:
  `gh workflow run CI --ref <branch> -f run_e2e=true`.
- CI: the `e2e` job runs the same command on an emulator; required for `main`, also on pushes to `dev-rc` and by
  `workflow_dispatch` (input `run_e2e`).
- Reports: `app/build/reports/androidTests/connected/`.
