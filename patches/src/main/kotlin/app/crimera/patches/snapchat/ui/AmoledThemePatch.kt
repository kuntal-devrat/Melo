/*
 * Meloneko Snapchat AMOLED black theme patch.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.ui

import app.crimera.patches.snapchat.snapResourcePatch
import org.w3c.dom.Element

private const val META_AMOLED = "app.morphe.extension.snapchat.amoled"

@Suppress("unused")
val amoledThemePatch =
    snapResourcePatch(
        name = "AMOLED black theme",
        description = "Turns dark-mode backgrounds pure black (#000000) locally without modifying server calls.",
    ) {
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element
                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", META_AMOLED)
                meta.setAttribute("android:value", "true")
                app.appendChild(meta)
            }
        }
    }
