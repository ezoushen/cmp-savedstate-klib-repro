plugins {
    kotlin("multiplatform")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    iosArm64()
    iosSimulatorArm64()

    // This is the minimal `force + explicit-Google-dep` configuration that community members
    // converge on after hitting the primary "Could not find
    // org.jetbrains.androidx.(savedstate | lifecycle:lifecycle-viewmodel-savedstate)"
    // Kotlin/Native klib-resolver error on a richer dep graph.
    //
    // With this combination on CMP 1.10.3 + Kotlin 2.2.20, `linkDebugTestIosSimulatorArm64`
    // fails with:
    //
    //     e: Compilation failed: IrPropertySymbolImpl is already bound. Signature:
    //     androidx.lifecycle/SAVED_STATE_REGISTRY_OWNER_KEY|{}SAVED_STATE_REGISTRY_OWNER_KEY[0].
    //     Owner: PROPERTY name:SAVED_STATE_REGISTRY_OWNER_KEY visibility:public modality:FINAL [val]
    //
    // because the forced JetBrains 2.8.4 klib and the Google 2.9.4 klib both define the same
    // `SAVED_STATE_REGISTRY_OWNER_KEY` IR signature in the `androidx.lifecycle` package.
    //
    // Run (cacheKind=none is needed to surface the error deterministically; a warm ~/.konan klib
    // cache would otherwise mask it):
    //
    //     ./gradlew :lib:iosSimulatorArm64Test -Pkotlin.native.cacheKind=none
    //
    configurations.configureEach {
        resolutionStrategy {
            force("org.jetbrains.androidx.savedstate:savedstate:1.2.2")
            force("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.4")
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.ui)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        iosMain.dependencies {
            // Explicit Google KMP coord — the community's other half of the workaround to "satisfy
            // transitive references to the Google savedstate coord". Together with the JetBrains
            // 2.8.4 force above, this is what puts two klibs defining the same IR symbol on the
            // iOS link classpath and triggers the failure.
            implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.9.4")
        }
    }
}
