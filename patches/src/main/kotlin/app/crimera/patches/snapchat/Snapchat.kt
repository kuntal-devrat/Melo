/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat

import app.crimera.patches.snapchat.core.spoofSignaturePatch
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.BytecodePatchBuilder
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.ResourcePatchBuilder
import app.morphe.patcher.patch.SupportedAbi.ARM64_V8A
import app.morphe.patcher.patch.SupportedAbi.ARMEABI_V7A
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch

val COMPATIBILITY_SNAPCHAT =
    Compatibility(
        name = "Snapchat",
        packageName = "com.snapchat.android",
        apkFileType = ApkFileType.APK,
        appIconColor = 0xFFFC00,
        targets =
            listOf(
                AppTarget(
                    version = "14.36.1.0",
                    minSdk = 23,
                    versionCodes =
                        mapOf(
                            ARM64_V8A to 334322,
                            ARMEABI_V7A to 334322,
                        ),
                ),
            ),
    )

// Every Snapchat patch depends on signature spoofing so re-signed builds can log in.
fun snapBytecodePatch(
    name: String,
    description: String,
    default: Boolean = true,
    block: BytecodePatchBuilder.() -> Unit,
) = bytecodePatch(name = name, description = description, default = default) {
    compatibleWith(COMPATIBILITY_SNAPCHAT)
    dependsOn(spoofSignaturePatch)
    block()
}

fun snapResourcePatch(
    name: String,
    description: String,
    default: Boolean = true,
    block: ResourcePatchBuilder.() -> Unit,
) = resourcePatch(name = name, description = description, default = default) {
    compatibleWith(COMPATIBILITY_SNAPCHAT)
    dependsOn(spoofSignaturePatch)
    block()
}
