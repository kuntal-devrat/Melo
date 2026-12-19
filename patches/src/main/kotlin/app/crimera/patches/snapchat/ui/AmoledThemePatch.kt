/*
 * Meloneko Snapchat Material You & AMOLED black theme patch.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.ui

import app.crimera.patches.snapchat.snapResourcePatch
import org.w3c.dom.Element

private const val META_THEME = "app.morphe.extension.snapchat.amoled"

@Suppress("unused")
val amoledThemePatch =
    snapResourcePatch(
        name = "Theme",
        description = "Material You dynamic wallpaper/seed color theming and AMOLED black mode, toggled in Meloneko settings.",
    ) {
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element
                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", META_THEME)
                meta.setAttribute("android:value", "true")
                app.appendChild(meta)
            }
        }
    }
