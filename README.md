# BetterLectio (Native Android)

BetterLectio for Android is the native mobile version of BetterLectio, built with Kotlin and Jetpack Compose. It turns Lectio schedules, homework, assignments, messages, class information, and absence into a mobile experience designed for quick daily use.

![BetterLectio for Android](play-store/output/panorama.png)

The app talks directly to Lectio for core school data. Optional Supabase services add cross-device sync and BetterLectio account features without moving Lectio cookies off the device.

See [NATIVE_ANDROID_PLAN.md](./NATIVE_ANDROID_PLAN.md) for the full product/architecture plan.

## Requirements

- Android Studio (current stable / 2026.x)
- JDK 17+ (Studio embedded JBR is fine)
- Android SDK 36

## Open & run

1. Open the **`android/`** folder in Android Studio (not the monorepo root).
2. Wait for Gradle sync (Studio writes `local.properties` with `sdk.dir`).
3. Optional: copy `local.properties.example` → `local.properties` and set PostHog / Supabase overrides.
4. Run the **app** configuration on an emulator or device.

CLI:

```bash
cd android
# local.properties must contain sdk.dir=… (Studio creates this)
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

### What never goes on GitHub

Signing keys, `key.properties`, `local.properties`, and build outputs are gitignored: see `.gitignore` and [SIGNING.md](./SIGNING.md).

## Package

| | |
|--|--|
| Application ID | `dk.betterlectio.android` |
| Namespace | `dk.betterlectio.android` |
| Min SDK | 29 |
| Target / compile SDK | 36 |

Debug builds append `.debug` to the application id.

## Project layout (app module)

```
app/src/main/java/dk/betterlectio/android/
├── BetterLectioApp.kt          # Hilt Application + Timber
├── MainActivity.kt
├── core/
│   ├── di/                     # Hilt modules (OkHttp, …)
│   ├── model/                  # Domain models (Student, School)
│   └── result/                 # AppResult / AppError
└── ui/
    ├── components/
    ├── navigation/             # Bottom bar + NavHost (iOS tabs)
    ├── screens/                # Feature placeholders
    └── theme/                  # Brand Material 3 + Inter/Fraunces
```

## Stack (bootstrap)

- Kotlin, Jetpack Compose, Material 3 (AGP 9.2 / Compose BOM 2026.02)
- Navigation Compose
- Hilt **2.60+** + KSP (required for AGP 9)
- Coroutines / Flow
- OkHttp, Jsoup (ready for Lectio client)
- DataStore, Security Crypto
- Coil 3
- Timber
- **Supabase Kotlin** (postgrest / auth / functions): optional enhancement layer, iOS parity

## Supabase (optional)

Defaults match iOS `Info.plist` (public project URL + publishable key). Core Lectio works without a session.

| Capability | Implementation |
|------------|----------------|
| School list | `schools` table via PostgREST |
| Auth | Edge Function `lectio-auth` (QR mint → magic-link OTP); Lectio cookies stay on device |
| Homework done | RPCs + LWW merge (`clientUpdatedAt`); only numeric Lectio abs ids sync |
| Schedule | Best-effort week sync → `lessons` / `student_lessons` / `week_sync` |
| Lesson content | Best-effort `lessons.content` after detail open |
| Subjects | Mappings v2 RPCs; pull after session ready; push on edit |
| Session gate | Remote RPCs wait (≤15s) for login/cold-start mint so RLS does not race |

Override in `local.properties` or env:

```properties
SUPABASE_URL=https://….supabase.co
SUPABASE_ANON_KEY=sb_publishable_…
# or SUPABASE_PUBLISHABLE_KEY=…
```

### AGP 9 notes

Studio generated AGP 9 with built-in Kotlin. We set `android.disallowKotlinSourceSets=false` so KSP/Hilt can add generated sources. Prefer Hilt ≥ 2.59.

## Lectio client foundation

Package: `dk.betterlectio.android.core.lectio`

| Component | Role |
|-----------|------|
| `LectioClient` | Public façade: `get` / `postForm` / `postback` / `getBytes` |
| `LectioHttpEngine` | Manual redirects, cookie rotation, retries, serial limiter |
| `CredentialStore` | Encrypted session + student persistence |
| `SessionController` | `AuthState` + session-expired handling |
| `AuthSessionInstaller` | WebView cookies → validate → install session |
| `AspNetForm` / `StudentIdentityParser` | Scrape helpers for future endpoints |

### Adding a feature endpoint later

```kotlin
class ScheduleRepository @Inject constructor(
    private val client: LectioClient,
) {
    suspend fun week(year: Int, week: Int): AppResult<...> {
        val html = client.get("SkemaNy.aspx?...")
        // parse with Jsoup: do not reimplement cookies/redirects
    }
}
```

Session rules (iOS parity):

- Cookie header is the single source of truth (no system cookie jar)
- Empty `autologinkeyV2` / `ASP.NET_SessionId` Set-Cookie values are **ignored**
- UniLogin broker host ⇒ session expired
- Requests are serialized with a short cooldown

Run foundation tests:

```bash
./gradlew :app:testDebugUnitTest
```

## Lectio change radar (`core/radar`)

Every fresh Lectio page a repository parses goes through `ParserRadar.parse(layout, html, student, input) { parser }`:

- The parse runs inline as before; a parser exception becomes `AppError.Parsing` (never a crash) and the page is only cached once it parsed.
- On one low-priority background thread the result is judged against Lectio's own page (`PageContracts`, ports of the extension's `coverage()` rules for schedule, grades and both fravær tabs; for lektier and opgaver an empty parse is `suspect_empty` when the parser's anchor still has rows, or when the anchor is gone and the content area shows ≥ 3 rows).
- One `parser_run` event (schema 2, shared with the extension and iOS) is sent: static codes, row buckets, numeric school id, `lectio_version` from `#s_m_VersionInfoLink`, `sample_rate` (ok runs 25 % per student/page/day, failures always, each deduped per day). Never names, text or URLs: `ParserRunEventTest` checks every event over the whole corpus.
- Content is always shown; the one write derived from a parse (the backend schedule sync) is skipped when the verdict says lessons are missing (`missesContent`).
- `AppError.code` is the stable, R8-proof `failure_code` (literal per subtype; `AppErrorCodeTest` pins it). After a release build, `scripts/check-release-telemetry-codes.sh` checks that the minified APK still carries every code. Every event carries `platform=android` and `$geoip_disable=true` (beforeSend hook).

Adding a parsed page: add a `RadarLayout`, a `RadarInputs` mapping (with the parser's anchors), the repository hook and a corpus runner in `RadarCorpus`; `ParseHealthCorpusTest` then runs it over every fixture and adversarial mutation.

## Native message reactions

Message reactions use ordinary Lectio replies and row-scoped message edits;
there is no reaction backend or Supabase storage. The app implements the shared
`blr1` carrier protocol, resolves reactions onto their target messages, and
keeps malformed or unresolved carriers visible. Changing or removing a
reaction edits the same carrier, and removal stores no copy of the old emoji.
The parser turns Lectio's automatic `Redigeret af …` audit line into a compact,
localized edited-time label and also tolerates it on valid reaction carriers.

## Sent-message editing

Sent-message editing uses the native two-ViewState flow documented in
`../extension/docs/message-editing-protocol.md`, with Lectio-native eligibility.

The protocol is intentionally kept byte-compatible with the web extension and
iOS implementation.

## Next milestones

1. MitID login UI (uses `AuthSessionInstaller` + `WebViewCookieExtractor`)
2. Schedule scrape + UI
3. Remaining tabs (messages, homework, assignments, more)

## Release signing (Play)

See **[SIGNING.md](./SIGNING.md)**. Short version:

```bash
# Once: create upload keystore (if package never published)
keytool -genkeypair -v -keystore upload-keystore.jks \
  -keyalg RSA -keysize 2048 -validity 10000 -alias upload -storetype JKS

cp key.properties.example key.properties   # fill passwords
./scripts/build-release.sh                 # → app/build/outputs/bundle/release/app-release.aab
```

Release bundles also run PostHog's official `uploadPostHogProguardMappingsRelease`
task after R8 so crash frames match the exact shipped mapping. Install
`posthog-cli` 0.7.12+ and provide `POSTHOG_CLI_API_KEY` (personal key with error
tracking write and organization read); the EU host and project ID are configured
in Gradle. `scripts/build-release.sh` securely prompts for the key when the
environment variable is not already set. Mapping upload failure fails the release
build.

## Notes

- Do not commit `local.properties`, `key.properties`, or `*.jks` / signing secrets.
- Plan document lives at `NATIVE_ANDROID_PLAN.md`.
