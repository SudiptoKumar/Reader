package io.github.sudiptokumar.reader

import android.content.pm.PackageManager
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/**
 * The Show app icon switch: visible by default, and hiding it touches only the
 * launcher alias, never the activity that opens files.
 */
class AppIconTest {

    @Test
    fun shownAsksAndroidForTheEnabledState() {
        assertThat(Settings.launcherState(show = true))
            .isEqualTo(PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        assertThat(Settings.launcherState(show = false))
            .isEqualTo(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
    }

    @Test
    fun theDefaultStateShowsTheIcon() {
        assertThat(Settings.isShown(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)).isTrue()
        assertThat(Settings.isShown(PackageManager.COMPONENT_ENABLED_STATE_ENABLED)).isTrue()
        assertThat(Settings.isShown(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)).isFalse()
        assertThat(Settings.isShown(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER)).isFalse()
    }

    @Test
    fun onlyTheAliasCarriesTheLauncherEntry() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertThat(manifest).contains("android:name=\".LauncherAlias\"")
        assertThat(manifest).contains("android:targetActivity=\".MainActivity\"")
        assertThat(manifest.split("android.intent.category.LAUNCHER")).hasSize(2)
        // The alias is the only exported home entry: MainActivity itself is not
        // exported, and singleTop lets a viewer Settings tap reuse it on top.
        val main = Regex(
            "<activity\\s+android:name=\"\\.MainActivity\"[^>]*/>",
            RegexOption.DOT_MATCHES_ALL,
        ).find(manifest)!!.value
        assertThat(main).contains("android:exported=\"false\"")
        assertThat(main).contains("android:launchMode=\"singleTop\"")
        // Files still open with Reader while the icon is hidden.
        assertThat(manifest).contains("android.intent.action.VIEW")
        assertThat(manifest).contains(
            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        )
    }
}
