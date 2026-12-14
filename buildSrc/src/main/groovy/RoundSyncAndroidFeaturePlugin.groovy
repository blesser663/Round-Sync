import org.gradle.api.Plugin
import org.gradle.api.Project

class RoundSyncAndroidFeaturePlugin implements Plugin<Project> {
    @Override
    void apply(Project project) {
        project.pluginManager.apply('roundsync.android.library')
        def android = project.extensions.getByName('android')
        android.buildFeatures.compose = true
        project.dependencies {
            implementation project.dependencies.project(path: ':core:designsystem')
        }
    }
}
