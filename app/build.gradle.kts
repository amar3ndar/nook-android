plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.nezha.nook"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.nezha.nook"
        minSdk = 26
        targetSdk = 37
        versionCode = 8
        versionName = "1.5.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        // Installs next to the real app, so testing never touches its data.
        debug { applicationIdSuffix = ".debug" }
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
                keepRules { files.add(file("proguard-rules.pro")) }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.mozac.browser.engine.gecko)
    implementation(libs.mozac.browser.state)
    implementation(libs.mozac.browser.session.storage)
    implementation(libs.mozac.feature.session)
    implementation(libs.mozac.feature.tabs)
    implementation(libs.mozac.feature.app.links)
    implementation(libs.mozac.support.appservices)
    implementation(libs.mozac.feature.webauthn)
    implementation(libs.mozac.concept.toolbar) // supertype of the Places storages
    implementation(libs.mozac.feature.logins)
    implementation(libs.mozac.lib.dataprotect)
    implementation(libs.mozac.service.sync.logins)
    implementation(libs.mozac.feature.intent)
    implementation(libs.mozac.feature.webnotifications)
    implementation(libs.mozac.feature.webcompat)
    implementation(libs.mozac.feature.sitepermissions)
    implementation(libs.mozac.feature.media)
    implementation(libs.mozac.feature.prompts)
    implementation(libs.mozac.support.base)
    implementation(libs.mozac.support.utils)
    implementation(libs.mozac.concept.base)
    implementation(libs.mozac.support.webextensions)
    implementation(libs.reorderable)
    implementation(libs.mozac.browser.thumbnails)
    implementation(libs.mozac.feature.recentlyclosed)
    implementation(libs.mozac.concept.fetch)
    implementation(libs.mozac.browser.icons)
    implementation(libs.mozac.lib.state)
    implementation(libs.mozac.support.ktx)
    implementation(libs.mozac.concept.engine)
    implementation(libs.mozac.browser.storage.sync)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
// geckoview-omni bundles glean-native; app-services also requests it standalone. Prefer GeckoView's copy (same as Fenix).
configurations.configureEach {
    resolutionStrategy.capabilitiesResolution.withCapability("org.mozilla.telemetry:glean-native") {
        val gecko = candidates.firstOrNull {
            (it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier)?.module?.contains("geckoview") == true
        }
        if (gecko != null) select(gecko)
        because("use GeckoView's bundled Glean")
    }
}
