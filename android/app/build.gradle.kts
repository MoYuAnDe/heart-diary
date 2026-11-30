import cn.heartdiary.buildlogic.CommunityBuildPolicy
import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
    id("org.jetbrains.kotlin.plugin.compose")
}
fun httpsOrigin(value: String) = CommunityBuildPolicy.httpsOrigin(value)
val communityApplicationId = CommunityBuildPolicy.applicationId(providers.gradleProperty("heartDiaryApplicationId").orNull)
val explicitApiBase = providers.gradleProperty("heartDiaryApiBase").orNull
val heartDiaryApiBase = providers.gradleProperty("heartDiaryApiBase")
    .orElse("http://127.0.0.1:47831").get().trimEnd('/')
val legacyFixtureLogin = providers.gradleProperty("heartDiaryLegacyFixtureLogin").orNull == "true"
require(!legacyFixtureLogin || heartDiaryApiBase == "http://127.0.0.1:47831") {
    "Legacy fixture login is only available in loopback test builds"
}
require(heartDiaryApiBase == "http://127.0.0.1:47831" || httpsOrigin(heartDiaryApiBase)) {
    "Unsupported heartDiaryApiBase"
}
// Preflight uses a separately supplied origin and never inherits an author's instance.
val explicitHybridOrigin = providers.gradleProperty("heartDiaryHybridOrigin").orNull
val hybridOrigin = explicitHybridOrigin?.trimEnd('/') ?: "https://hybrid-unconfigured.invalid"
fun dedicatedHybridOrigin(value: String): Boolean = httpsOrigin(value) && runCatching {
    val host = URI(value).host.lowercase().trimEnd('.')
    !host.contains(':') && host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".invalid") &&
        host != "0.0.0.0" && !host.startsWith("127.")
}.getOrDefault(false)
val isolatedUpdateOrigin = "https://127.0.0.1:47832"
val updateOrigin = providers.gradleProperty("heartDiaryUpdateOrigin")
    .orElse(if (httpsOrigin(heartDiaryApiBase)) heartDiaryApiBase else if (legacyFixtureLogin) "https://updates-unconfigured.invalid" else isolatedUpdateOrigin).get().trimEnd('/')
require(httpsOrigin(updateOrigin) && (updateOrigin != isolatedUpdateOrigin || (heartDiaryApiBase == "http://127.0.0.1:47831" && !legacyFixtureLogin))) {
    "Unsupported update origin for this build"
}
require(!httpsOrigin(heartDiaryApiBase) || CommunityBuildPolicy.sameHttpsOrigin(heartDiaryApiBase, updateOrigin)) {
    "HTTPS API and updates must use the same origin so device credentials remain scoped"
}
val isolatedUpgradeTarget = providers.gradleProperty("heartDiaryIsolatedUpgradeTarget").orNull
require(isolatedUpgradeTarget == null || (isolatedUpgradeTarget == "1042" && updateOrigin == isolatedUpdateOrigin)) {
    "Higher test versions require the isolated update origin"
}
val explicitVersion = providers.gradleProperty("heartDiaryVersionCode").orNull
val configuredVersion = explicitVersion?.let(CommunityBuildPolicy::versionCode) ?: 1
val explicitVersionName = providers.gradleProperty("heartDiaryVersionName").orNull
require(explicitVersionName == null || (explicitVersion != null && isolatedUpgradeTarget == null &&
    explicitVersionName.matches(Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,79}")))) {
    "heartDiaryVersionName requires an explicit release version code and a valid version name"
}
val signingStore = providers.environmentVariable("HEART_DIARY_SIGNING_STORE_FILE").orNull?.let { file(it) }
val signingPasswordFile = providers.environmentVariable("HEART_DIARY_SIGNING_PASSWORD_FILE").orNull?.let { file(it) }
val signingKeyPasswordFile = providers.environmentVariable("HEART_DIARY_SIGNING_KEY_PASSWORD_FILE").orNull?.let { file(it) }
    ?: signingPasswordFile
val signingAlias = providers.environmentVariable("HEART_DIARY_SIGNING_ALIAS").orNull
val signingStoreType = providers.environmentVariable("HEART_DIARY_SIGNING_STORE_TYPE").orElse("PKCS12").get()
require(signingStoreType in setOf("PKCS12", "JKS")) { "HEART_DIARY_SIGNING_STORE_TYPE must be PKCS12 or JKS" }
val signingReady = signingStore?.isFile == true && signingPasswordFile?.isFile == true &&
    signingKeyPasswordFile?.isFile == true && !signingAlias.isNullOrBlank()
val releaseSigner = CommunityBuildPolicy.fingerprint(
    providers.gradleProperty("heartDiarySignerSha256").orElse(providers.environmentVariable("HEART_DIARY_ANDROID_SIGNER_SHA256")).orNull, false)
val explicitDebugSigner = CommunityBuildPolicy.fingerprint(
    providers.gradleProperty("heartDiaryDebugSignerSha256").orElse(providers.environmentVariable("HEART_DIARY_ANDROID_DEBUG_SIGNER_SHA256")).orNull, false)
val validateCommunityRelease = tasks.register("validateCommunityRelease") {
    doLast {
        val actualSigner = if (signingReady) CommunityBuildPolicy.certificateFingerprint(
            requireNotNull(signingStore).toPath(), signingStoreType,
            requireNotNull(signingPasswordFile).readText().trim().toCharArray(), signingAlias) else ""
        CommunityBuildPolicy.validateRelease(explicitApiBase, heartDiaryApiBase, updateOrigin,
            legacyFixtureLogin, isolatedUpgradeTarget != null, explicitVersion, explicitVersionName,
            releaseSigner, signingReady, actualSigner)
    }
}
val validateHybridValidation = tasks.register("validateHybridValidation") {
    doLast {
        require(explicitHybridOrigin != null && dedicatedHybridOrigin(hybridOrigin)) {
            "hybridValidation requires an explicit dedicated HTTPS hostname or IPv4 origin via heartDiaryHybridOrigin; defaults, loopback and IPv6 literals are forbidden"
        }
        require(explicitApiBase == null && !providers.gradleProperty("heartDiaryUpdateOrigin").isPresent) {
            "hybridValidation uses only heartDiaryHybridOrigin for both API and update checks"
        }
        require(!legacyFixtureLogin && isolatedUpgradeTarget == null) {
            "hybridValidation cannot use fixture login or the isolated update test target"
        }
    }
}
tasks.configureEach {
    if (name.contains("Release", ignoreCase = true) && name != "validateCommunityRelease") dependsOn(validateCommunityRelease)
    if (name.contains("HybridValidation", ignoreCase = true) && name != "validateHybridValidation") dependsOn(validateHybridValidation)
}
android {
    namespace = "cn.heartdiary.m1.lab"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = communityApplicationId
        manifestPlaceholders["heartDiaryTestDocumentsAuthority"] = "$communityApplicationId.test.documents"
        minSdk = 29
        targetSdk = 35
        versionCode = isolatedUpgradeTarget?.toInt() ?: configuredVersion
        versionName = when {
            isolatedUpgradeTarget != null -> "update-test-1042"
            explicitVersionName != null -> explicitVersionName
            explicitVersion != null -> "community-$configuredVersion"
            else -> "0.1.0-dev"
        }
        buildConfigField("boolean", "LEGACY_FIXTURE_LOGIN", legacyFixtureLogin.toString())
        // An unset signer never matches an installed APK; update verification fails closed.
        buildConfigField("String", "UPDATE_SIGNER_SHA256", "\"\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (signingReady) create("heartDiary") {
            storeFile = signingStore
            storePassword = requireNotNull(signingPasswordFile).readText().trim()
            keyAlias = signingAlias
            keyPassword = requireNotNull(signingKeyPasswordFile).readText().trim()
            storeType = signingStoreType
        }
    }
    val localDebugSigning = signingConfigs.getByName("debug")
    // Reuse a developer's existing debug certificate. AGP creates its normal debug key
    // on the first build; a second invocation can then pin it for updater tests.
    val debugSigner = explicitDebugSigner.ifEmpty {
        localDebugSigning.storeFile?.takeIf { it.isFile }?.let { store ->
            CommunityBuildPolicy.certificateFingerprint(store.toPath(), localDebugSigning.storeType ?: "JKS",
                requireNotNull(localDebugSigning.storePassword).toCharArray(), localDebugSigning.keyAlias)
        } ?: ""
    }
    buildTypes {
        getByName("debug") {
            signingConfig = localDebugSigning
            buildConfigField("String", "API_BASE", "\"$heartDiaryApiBase\"")
            buildConfigField("String", "UPDATE_BASE", "\"$updateOrigin\"")
            buildConfigField("String", "UPDATE_SIGNER_SHA256", "\"$debugSigner\"")
        }
        getByName("release") {
            signingConfig = signingConfigs.findByName("heartDiary")
            isDebuggable = false
            buildConfigField("String", "API_BASE", "\"$heartDiaryApiBase\"")
            buildConfigField("String", "UPDATE_BASE", "\"$updateOrigin\"")
            buildConfigField("String", "UPDATE_SIGNER_SHA256", "\"$releaseSigner\"")
        }
        create("uiPreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".uipreview"
            versionNameSuffix = "-ui-preview"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "debug"
            buildConfigField("String", "API_BASE", "\"http://127.0.0.1:47831\"")
            buildConfigField("String", "UPDATE_BASE", "\"https://127.0.0.1:47832\"")
            buildConfigField("boolean", "LEGACY_FIXTURE_LOGIN", "false")
        }
        create("hybridValidation") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".hybridvalidation"
            versionNameSuffix = "-cloud-preflight"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "debug"
            buildConfigField("String", "API_BASE", "\"$hybridOrigin\"")
            buildConfigField("String", "UPDATE_BASE", "\"$hybridOrigin\"")
            buildConfigField("boolean", "LEGACY_FIXTURE_LOGIN", "false")
        }
    }
    sourceSets["main"].assets.srcDir(rootProject.file("../backend/src/features/footprint-map/public"))
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            it.systemProperty("maven.repo.local", providers.systemProperty("maven.repo.local")
                .orElse(gradle.gradleUserHomeDir.resolve("caches/heart-diary-robolectric").absolutePath).get())
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
            )
            it.maxHeapSize = "2g"
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
kapt { arguments { arg("room.schemaLocation", "$projectDir/schemas") } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    kapt("androidx.room:room-compiler:2.7.2")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    add("uiPreviewImplementation", "androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

// Preview packages are isolated from the installable community application.
androidComponents {
    onVariants(selector().withBuildType("uiPreview")) { variant ->
        variant.outputs.forEach { output -> output.versionCode.set(1) }
    }
    onVariants(selector().withBuildType("hybridValidation")) { variant ->
        variant.outputs.forEach { output -> output.versionCode.set(1) }
    }
}
