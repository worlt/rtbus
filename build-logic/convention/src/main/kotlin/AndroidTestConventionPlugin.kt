import com.android.build.api.dsl.TestExtension
import com.trackr.buildlogic.TrackrVersions
import com.trackr.buildlogic.configureAndroidCommon
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

class AndroidTestConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.test")

            extensions.configure<TestExtension> {
                configureAndroidCommon(this)
                defaultConfig.targetSdk = TrackrVersions.TARGET_SDK
            }
        }
    }
}
