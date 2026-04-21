# CMP savedstate iOS klib-resolver reproducer

Minimal reproducer for the Kotlin/Native klib-resolver / duplicate-IR-symbol failure that
surfaces in Kotlin Multiplatform libraries using Compose Multiplatform 1.10.3 when they
run iOS unit tests.

The underlying root cause is the same thin-wrapper-with-`dependencies`-metadata bug that
JetBrains already fixed for `annotation-internal` / `collection-internal` in
[compose-multiplatform-core PR #1819][pr1819], applied to the `annotation` and `collection`
families via the "dumb klib" pattern — but not yet extended to the `savedstate` and
`lifecycle-viewmodel-savedstate` families.

## Environment

- Compose Multiplatform **1.10.3**
- Kotlin **2.2.20**
- Gradle 8.14
- macOS arm64

## Run

```
./gradlew :lib:iosSimulatorArm64Test -Pkotlin.native.cacheKind=none
```

**`-Pkotlin.native.cacheKind=none` is required to surface the failure.** A warm
`~/.konan/kotlin-native-prebuilt-*/klib/cache/ios_simulator_arm64-gSTATIC-user-pl/` from
an earlier build on the same machine will mask the IR-level error because the static
compile cache doesn't re-deserialize all transitive IR at link time. CI self-hosted runners
without a warm cache hit it every time.

## Expected failure

```
> Task :lib:linkDebugTestIosSimulatorArm64 FAILED
e: Compilation failed: IrPropertySymbolImpl is already bound. Signature:
   androidx.lifecycle/SAVED_STATE_REGISTRY_OWNER_KEY|{}SAVED_STATE_REGISTRY_OWNER_KEY[0].
   Owner: PROPERTY name:SAVED_STATE_REGISTRY_OWNER_KEY visibility:public modality:FINAL [val]
 * Compiler version: 2.2.20
 * Output kind: PROGRAM
```

## What triggers it

Two iOS klibs end up on the final `linkDebugTest*` classpath, both defining the same
IR signature `androidx.lifecycle/SAVED_STATE_REGISTRY_OWNER_KEY`:

1. `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate-iossimulatorarm64:2.8.4`
   — the last version that publishes a real standalone iOS klib via `available-at`. Community
   members force-pin to this version because the native versions (2.8.5 onward, including
   2.9.x and 2.10.0) are thin wrappers whose iOS klib `files` arrays are empty and whose
   redirection is encoded as Gradle-module `dependencies` rather than klib-level `available-at`.
   The Kotlin/Native klib resolver follows only `available-at`, so the thin-wrapper form is
   reported as `Could not find "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate"`.

2. `androidx.lifecycle:lifecycle-viewmodel-savedstate-iossimulatorarm64:2.9.4` — the Google
   KMP klib (Google started publishing iOS klibs for this coord in 2.9.0).

They have different klib `unique_name` so K/N's unique-name dedup doesn't fire, and IR
deserialization at `Output kind: PROGRAM` (test link) hits `IrSymbolBase.bind` →
already-bound on the second one.

`linkDebugFramework*` / `assembleXCFramework` (output kind FRAMEWORK) do **not** trip this
— only the test-program link fully re-deserializes transitive IR.

## Primary symptom (`"Could not find"` form)

There is a primary, more common symptom whose "fix" by the community is the exact
configuration demonstrated above — which makes this reproducer secondary. The primary
symptom is:

```
e: KLIB resolver: Could not find "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate" in […]
```

or the sibling form for `org.jetbrains.androidx.savedstate:savedstate`. It surfaces when a
KMP library's iOS dep graph contains at least one klib that hard-codes the JetBrains
coord in its klib `depends` metadata. In today's ecosystem that includes Koin 4.x
`koin-core-viewmodel` / `koin-compose-viewmodel`, and transitively most other KMP libs
that touch them.

This repo's minimal build.gradle.kts with just Koin **does** link successfully — the iOS
klib resolver still finds the Google 2.9.4 klib via the JB 2.9.6 thin-wrapper's Gradle
`dependencies` metadata. But in a richer real-world dep graph (moko-resources + rive-cmp +
mvvmc + cupertino-adaptive + multiplatform-settings + kmp-observableviewmodel + …), the
same dependency chain produces `Could not find`. I have not bisected which specific extra
dep tips it over in a minimal project; happy to narrow down further if a maintainer wants.

A real-world 100%-reproducible project for the primary form is at
[seekrtech/stforestkit@chore/bump-shared-versions-0.2.14][stforestkit-branch] — remove
the `force("…:savedstate:1.2.2")` line and/or the `:jb-lifecycle-savedstate-stub` subproject
from `STForestKit/build.gradle.kts` and run
`./gradlew :STForestKit:iosSimulatorArm64Test -Pkotlin.native.cacheKind=none`.

## Workaround we ship today

See `STForestKit/build.gradle.kts` and `jb-lifecycle-savedstate-stub/build.gradle.kts`
in the stforestkit repo linked above. Two halves, one per affected JetBrains coord:

1. `savedstate:savedstate` → Gradle resolutionStrategy force to 1.2.2 (last version with a
   real iOS klib via `available-at`).
2. `lifecycle:lifecycle-viewmodel-savedstate` → local subproject that publishes an empty
   klib with `unique_name` matching the JetBrains coord. Forcing to 2.8.4 is NOT used
   because of the duplicate-symbol collision demonstrated here.

This is exactly the compatibility-stub pattern PR #1819 applied to `annotation-internal` /
`collection-internal`, one artifact over.

## Proposed upstream fix

**Extend compose-multiplatform-core PR #1819's dumb-klib treatment to
`savedstate:savedstate` and `lifecycle:lifecycle-viewmodel-savedstate`.** Publish empty
iOS klibs whose `unique_name` matches the JetBrains coord and whose Gradle-module
`dependencies` declare the real `androidx.*` artifact. Backward-compatible with existing
klibs; fixes both the "Could not find" form (primary) and the downstream
force-then-collision chain (secondary) in one shot.

Alternatively, add iOS targets to `redirectForTargets` for both coords in the
artifact-redirecting configuration from [PR #1267][pr1267] — the PR body shows these
coords are configured with `redirectForTargets = [android]` only, unlike
`lifecycle-viewmodel` and `lifecycle-runtime` which list the full iOS + desktop + linux set.

## References

- [compose-multiplatform-core PR #1819][pr1819] — Provide dumb klibs for annotation and collection modules (template)
- [compose-multiplatform-core PR #1267][pr1267] — Per-module artifact redirecting
- [compose-multiplatform-core PR #1207](https://github.com/JetBrains/compose-multiplatform-core/pull/1207) — Commonize savedstate modules
- [compose-multiplatform #4277](https://github.com/JetBrains/compose-multiplatform/issues/4277) — iOS build fails because of annotation-internal (same class, fixed by PR #1819)
- [compose-multiplatform #4961](https://github.com/JetBrains/compose-multiplatform/issues/4961) — KLIB resolver: Could not find annotation-internal
- [compose-multiplatform #2929](https://github.com/JetBrains/compose-multiplatform/issues/2929) — IrSimpleFunctionPublicSymbolImpl is already bound (cousin)
- [compose-multiplatform #4174](https://github.com/JetBrains/compose-multiplatform/issues/4174) — IllegalStateException: IrPropertyPublicSymbolImpl (cousin)
- [InsertKoinIO/koin #2264](https://github.com/InsertKoinIO/koin/issues/2264) — KLIB resolver: Could not find org.jetbrains.androidx.savedstate:savedstate (primary-form for the sibling coord; open, milestone 4.2.0)
- [JetBrains YouTrack KT-67979](https://youtrack.jetbrains.com/issue/KT-67979/) — Linking executable for iOS fails with compose-multiplatform due to symbol mismatch

[pr1819]: https://github.com/JetBrains/compose-multiplatform-core/pull/1819
[pr1267]: https://github.com/JetBrains/compose-multiplatform-core/pull/1267
[stforestkit-branch]: https://github.com/seekrtech/stforestkit/tree/chore/bump-shared-versions-0.2.14
