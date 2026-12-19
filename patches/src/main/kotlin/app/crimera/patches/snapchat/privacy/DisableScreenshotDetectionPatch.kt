/*
 * Meloneko Snapchat screenshot & screen-recording detection bypass.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.privacy

import app.crimera.patches.snapchat.COMPATIBILITY_SNAPCHAT
import app.crimera.patches.snapchat.removeUsesPermissions
import app.crimera.patches.snapchat.snapBytecodePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.resourcePatch

// Android 14+ Activity.registerScreenCaptureCallback wrapper (14.36.1.0: Lzu3;->b).
object RegisterScreenCaptureFingerprint : Fingerprint(
    returnType = "V",
    filters =
        listOf(
            methodCall(definingClass = "Landroid/app/Activity;", name = "registerScreenCaptureCallback"),
        ),
)

// Android 14+ Activity.unregisterScreenCaptureCallback wrapper (14.36.1.0: Ln10;->s).
object UnregisterScreenCaptureFingerprint : Fingerprint(
    returnType = "V",
    filters =
        listOf(
            methodCall(definingClass = "Landroid/app/Activity;", name = "unregisterScreenCaptureCallback"),
        ),
)

// Android 15+ WindowManager.addScreenRecordingCallback wrapper (14.36.1.0: Lev3;->c).
object AddScreenRecordingFingerprint : Fingerprint(
    returnType = "I",
    filters =
        listOf(
            methodCall(definingClass = "Landroid/view/WindowManager;", name = "addScreenRecordingCallback"),
        ),
)

// Android 15+ WindowManager.removeScreenRecordingCallback wrapper (14.36.1.0: Lev3;->m).
object RemoveScreenRecordingFingerprint : Fingerprint(
    returnType = "V",
    filters =
        listOf(
            methodCall(definingClass = "Landroid/view/WindowManager;", name = "removeScreenRecordingCallback"),
        ),
)

// Legacy MediaStore screenshot ContentObserver (14.36.1.0: Lwh90;->call).
object ScreenshotWatchmanFingerprint : Fingerprint(
    name = "call",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    strings = listOf("init screenshotWatchman"),
    filters =
        listOf(
            methodCall(definingClass = "Landroid/content/ContentResolver;", name = "registerContentObserver"),
        ),
)

private val removeScreenDetectPermissionsPatch =
    resourcePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        execute {
            document("AndroidManifest.xml").use {
                it.removeUsesPermissions(
                    setOf(
                        "android.permission.DETECT_SCREEN_CAPTURE",
                        "android.permission.DETECT_SCREEN_RECORDING",
                    ),
                )
            }
        }
    }

@Suppress("unused")
val disableScreenshotDetectionPatch =
    snapBytecodePatch(
        name = "Disable screenshot and screen recording detection",
        description = "Blocks local screenshot and screen-recording detection callbacks and MediaStore observer. Off by default due to higher account/DMCA risk.",
        default = false,
    ) {
        dependsOn(removeScreenDetectPermissionsPatch)

        execute {
            // Static wrappers have registerCount == paramCount, so avoid local v0.
            RegisterScreenCaptureFingerprint.method.addInstructions(0, "return-void")
            UnregisterScreenCaptureFingerprint.method.addInstructions(0, "return-void")
            RemoveScreenRecordingFingerprint.method.addInstructions(0, "return-void")

            // Return 0 (SCREEN_RECORDING_STATE_NOT_VISIBLE) using param register p0.
            AddScreenRecordingFingerprint.method.addInstructions(
                0,
                """
                const/4 p0, 0x0
                return p0
                """.trimIndent(),
            )

            // Skip only the MediaStore.Images ContentObserver registration; keep trace/other switch cases intact.
            val regIdx = ScreenshotWatchmanFingerprint.instructionMatches[0].index
            ScreenshotWatchmanFingerprint.method.replaceInstruction(regIdx, "nop")
        }
    }
