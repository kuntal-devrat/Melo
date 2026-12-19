/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.core

import app.crimera.patches.snapchat.snapResourcePatch
import org.w3c.dom.Element

private const val FLAG = "app.morphe.extension.snapchat.disclaimer"

@Suppress("unused")
val disclaimerPatch =
    snapResourcePatch(
        name = "Show disclaimer",
        description = "Shows a one-time warning before the login screen that modified Snapchat builds risk account bans.",
    ) {
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element
                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", FLAG)
                meta.setAttribute("android:value", "true")
                app.appendChild(meta)
            }
        }
    }
