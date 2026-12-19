/*
 * Meloneko Snapchat startup tab patch.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.ui

import app.crimera.patches.snapchat.snapResourcePatch
import org.w3c.dom.Element

private const val META_OPEN_CHATS = "app.morphe.extension.snapchat.open_chats"

@Suppress("unused")
val openChatsOnLaunchPatch =
    snapResourcePatch(
        name = "Open to Chats on launch",
        description = "Starts on the Chats tab instead of the Camera on cold launch.",
        default = false,
    ) {
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element
                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", META_OPEN_CHATS)
                meta.setAttribute("android:value", "true")
                app.appendChild(meta)
            }
        }
    }
