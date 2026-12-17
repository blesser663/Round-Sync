@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class SecretParcelable(
    val secret: String,
) : Parcelable {
    override fun writeToParcel(
        dest: Parcel,
        flags: Int,
    ) {
        dest.writeString(secret)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<SecretParcelable> {
        override fun createFromParcel(source: Parcel): SecretParcelable =
            SecretParcelable(source.readString().orEmpty())

        override fun newArray(size: Int): Array<SecretParcelable?> = arrayOfNulls(size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class RemoteConfigSavedStateTestSupportTest {
    @Test
    fun scannerFindsSecretsInNestedBundlesCollectionsAndMaps() {
        val nested = Bundle().apply { putString("nested", "nested-secret") }
        val list = arrayListOf("list-secret")
        val map = linkedMapOf("key" to "map-secret")
        val bundle =
            Bundle().apply {
                putBundle("bundle", nested)
                putStringArrayList("list", list)
                putSerializable("map", map)
            }

        val strings = bundle.allStrings()

        assertTrue(strings.any { it.contains("nested-secret") })
        assertTrue(strings.any { it.contains("list-secret") })
        assertTrue(strings.any { it.contains("map-secret") })
    }

    @Test
    fun scannerFindsSecretInsideParcelable() {
        val bundle =
            Bundle().apply {
                putParcelable("parcelable", SecretParcelable("parcelable-secret"))
            }

        assertTrue(bundle.allStrings().any { it.contains("parcelable-secret") })
    }
}
