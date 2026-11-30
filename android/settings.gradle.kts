pluginManagement {
    repositories { maven("https://dl.google.com/dl/android/maven2/"); maven("https://repo.maven.apache.org/maven2/") }
    resolutionStrategy.eachPlugin {
        when (requested.id.id) {
            "com.android.application" -> useModule("com.android.tools.build:gradle:${requested.version}")
            "org.jetbrains.kotlin.android", "org.jetbrains.kotlin.kapt" -> useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:${requested.version}")
            "org.jetbrains.kotlin.plugin.compose" -> useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${requested.version}")
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { maven("https://dl.google.com/dl/android/maven2/"); maven("https://repo.maven.apache.org/maven2/") }
}
rootProject.name = "HeartDiaryCommunity"
include(":app")
