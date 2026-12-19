/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.location

import app.crimera.patches.snapchat.COMPATIBILITY_SNAPCHAT
import app.crimera.patches.snapchat.disableComponents
import app.crimera.patches.snapchat.removeUsesPermissions
import app.crimera.patches.snapchat.returnNull
import app.crimera.patches.snapchat.snapBytecodePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.resourcePatch

// 14.36.1.0: Lq61;->a()Ljava/lang/String;
object LocationProviderFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    strings = listOf("fused", "gps", "network"),
    filters =
        listOf(
            methodCall(definingClass = "Landroid/location/LocationManager;", name = "getAllProviders"),
        ),
)

private val removeLocationPermissionsPatch =
    resourcePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        execute {
            document("AndroidManifest.xml").use {
                it.removeUsesPermissions(
                    setOf(
                        "android.permission.ACCESS_FINE_LOCATION",
                        "android.permission.ACCESS_COARSE_LOCATION",
                        "android.permission.ACCESS_BACKGROUND_LOCATION",
                        "android.permission.ACCESS_MEDIA_LOCATION",
                        "android.permission.FOREGROUND_SERVICE_LOCATION",
                    ),
                )
                it.disableComponents(
                    setOf(
                        "com.snap.location.loda.bindings.LodaDaemonService",
                        "com.snap.location.loda.bindings.LodaMainAppMailboxService",
                        "com.snap.location.loda.bindings.GeofenceBroadcastReceiver",
                    ),
                )
            }
        }
    }

@Suppress("unused")
val disableLocationPatch =
    snapBytecodePatch(
        name = "Disable location",
        description = "Removes location permissions and reports no usable location provider.",
    ) {
        dependsOn(removeLocationPermissionsPatch)
        execute { LocationProviderFingerprint.method.returnNull() }
    }
