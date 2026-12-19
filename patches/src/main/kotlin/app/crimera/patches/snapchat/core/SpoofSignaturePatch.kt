/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.core

import app.crimera.patches.snapchat.COMPATIBILITY_SNAPCHAT
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import org.w3c.dom.Element

private const val ORIGINAL_FACTORY = "com.snap.ms.notification.slimprocess.SlimPushAppComponentFactory"
private const val SPOOF_FACTORY = "app.morphe.extension.snapchat.SnapAppComponentFactory"

private val snapchatExtensionPatch =
    bytecodePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        extendWith("extensions/snapchat.mpe")
    }

@Suppress("unused")
val spoofSignaturePatch =
    resourcePatch(
        name = "Spoof Snapchat signature",
        description = "Required for login: reports Snapchat's original public certificate to in-process readers.",
    ) {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        dependsOn(snapchatExtensionPatch)

        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element
                val current = app.getAttribute("android:appComponentFactory")
                check(current == ORIGINAL_FACTORY) { "Unexpected appComponentFactory: '$current'" }
                app.setAttribute("android:appComponentFactory", SPOOF_FACTORY)
            }
        }
    }
