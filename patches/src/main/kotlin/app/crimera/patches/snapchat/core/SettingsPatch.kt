/*
 * Meloneko Snapchat runtime settings patch.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.core

import app.crimera.patches.snapchat.snapResourcePatch
import org.w3c.dom.Element

private const val SETTINGS_ACTIVITY = "app.morphe.extension.snapchat.SnapchatSettingsActivity"
private const val META_SETTINGS = "app.morphe.extension.snapchat.settings"

@Suppress("unused")
val snapchatSettingsPatch =
    snapResourcePatch(
        name = "Add settings",
        description = "Adds a Meloneko settings shortcut on the Snapchat app icon to toggle patches at runtime.",
    ) {
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element

                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", META_SETTINGS)
                meta.setAttribute("android:value", "true")
                app.appendChild(meta)

                val activity = manifest.createElement("activity")
                activity.setAttribute("android:name", SETTINGS_ACTIVITY)
                activity.setAttribute("android:label", "Meloneko settings")
                activity.setAttribute("android:exported", "true")
                activity.setAttribute("android:theme", "@android:style/Theme.DeviceDefault.NoActionBar")
                app.appendChild(activity)
            }
        }
    }
