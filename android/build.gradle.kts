buildscript { configurations.classpath { resolutionStrategy.activateDependencyLocking() } }
plugins {
    id("com.android.application") version "8.9.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.kapt") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
}
allprojects { dependencyLocking { lockAllConfigurations() } }
tasks.register("downloadPublicDependencies") {
    doLast {
        configurations.detachedConfiguration(dependencies.create("com.android.tools.build:aapt2:8.9.2-12782657:windows")).resolve()
        allprojects.forEach { project ->
            project.configurations.filter { it.isCanBeResolved }.forEach { configuration ->
                configuration.incoming.artifactView {
                    componentFilter { it is org.gradle.api.artifacts.component.ModuleComponentIdentifier }
                }.files.files
            }
        }
    }
}
