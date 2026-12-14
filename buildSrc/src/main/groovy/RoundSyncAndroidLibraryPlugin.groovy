import org.gradle.api.Plugin
import org.gradle.api.Project

class RoundSyncAndroidLibraryPlugin implements Plugin<Project> {
    @Override
    void apply(Project project) {
        project.pluginManager.apply('com.android.library')
        project.pluginManager.apply('org.jetbrains.kotlin.android')
        def android = project.extensions.getByName('android')
        android.compileSdk = 34
        android.defaultConfig.minSdk = 23
        android.compileOptions {
            sourceCompatibility = org.gradle.api.JavaVersion.VERSION_17
            targetCompatibility = org.gradle.api.JavaVersion.VERSION_17
        }
        project.tasks.configureEach { task ->
            if (task.hasProperty('kotlinOptions')) {
                task.kotlinOptions.jvmTarget = '17'
            }
        }
        android.testOptions {
            unitTests.includeAndroidResources = true
        }
        android.lint {
            abortOnError = true
        }
    }
}
