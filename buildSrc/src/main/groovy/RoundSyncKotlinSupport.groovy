import org.gradle.api.Project

final class RoundSyncKotlinSupport {
    private RoundSyncKotlinSupport() {}

    static void configureJvm17(Project project) {
        // buildSrc only compiles against the Gradle API, so resolve the Kotlin plugin's
        // JvmTarget enum from the extension's classloader instead of adding KGP to buildSrc.
        def kotlin = project.extensions.getByName('kotlin')
        def jvmTargetType = Class.forName(
                'org.jetbrains.kotlin.gradle.dsl.JvmTarget',
                true,
                kotlin.class.classLoader
        )
        def jvm17 = jvmTargetType.enumConstants.find { it.name() == 'JVM_17' }
        if (jvm17 == null) {
            throw new IllegalStateException('Kotlin JvmTarget.JVM_17 is unavailable')
        }
        kotlin.compilerOptions.jvmTarget.set(jvm17)
    }
}
