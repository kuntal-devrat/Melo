/*
 * Meloneko Snapchat screenshot & screen-recording detection bypass.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.privacy

import app.crimera.patches.snapchat.COMPATIBILITY_SNAPCHAT
import app.crimera.patches.snapchat.core.spoofSignaturePatch
import app.crimera.patches.snapchat.snapBytecodePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import org.w3c.dom.Element

private const val PRIVACY_HOOKS = "Lapp/morphe/extension/snapchat/SnapchatPrivacyHooks;"
private const val META_BYPASS = "app.morphe.extension.snapchat.screenshot_bypass"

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

// Adds meta-data flag while keeping DETECT_SCREEN_* permissions intact so stock mode works when toggled off.
private val screenshotBypassMetaPatch =
    resourcePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        dependsOn(spoofSignaturePatch)
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element
                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", META_BYPASS)
                meta.setAttribute("android:value", "true")
                app.appendChild(meta)
            }
        }
    }

@Suppress("unused")
val disableScreenshotDetectionPatch =
    snapBytecodePatch(
        name = "Disable screenshot and screen recording detection",
        description = "Adds a runtime toggle (off by default in Meloneko settings) to block screenshot and screen-recording detection callbacks. Higher account/DMCA risk.",
        default = true,
    ) {
        dependsOn(screenshotBypassMetaPatch)
        extendWith("extensions/snapchat.mpe")

        execute {
            RegisterScreenCaptureFingerprint.method.addInstructions(
                0,
                """
                invoke-static {p0, p1, p2}, $PRIVACY_HOOKS->registerScreenCaptureIfAllowed(Landroid/app/Activity;Ljava/util/concurrent/Executor;Landroid/app/Activity${'$'}ScreenCaptureCallback;)V
                return-void
                """.trimIndent(),
            )

            UnregisterScreenCaptureFingerprint.method.addInstructions(
                0,
                """
                invoke-static {p0, p1}, $PRIVACY_HOOKS->unregisterScreenCapture(Landroid/app/Activity;Landroid/app/Activity${'$'}ScreenCaptureCallback;)V
                return-void
                """.trimIndent(),
            )

            AddScreenRecordingFingerprint.method.addInstructions(
                0,
                """
                invoke-static {p0, p1, p2}, $PRIVACY_HOOKS->addScreenRecordingIfAllowed(Landroid/view/WindowManager;Ljava/util/concurrent/Executor;Ljava/util/function/Consumer;)I
                move-result p0
                return p0
                """.trimIndent(),
            )

            RemoveScreenRecordingFingerprint.method.addInstructions(
                0,
                """
                invoke-static {p0, p1}, $PRIVACY_HOOKS->removeScreenRecording(Landroid/view/WindowManager;Ljava/util/function/Consumer;)V
                return-void
                """.trimIndent(),
            )

            val regIdx = ScreenshotWatchmanFingerprint.instructionMatches[0].index
            val ins = ScreenshotWatchmanFingerprint.method.implementation!!.instructions.elementAt(regIdx) as FiveRegisterInstruction
            val rResolver = ins.registerC
            val rUri = ins.registerD
            val rNotify = ins.registerE
            val rObserver = ins.registerF
            ScreenshotWatchmanFingerprint.method.replaceInstruction(
                regIdx,
                "invoke-static {v$rResolver, v$rUri, v$rNotify, v$rObserver}, " +
                    "$PRIVACY_HOOKS->registerObserverIfAllowed(Landroid/content/ContentResolver;Landroid/net/Uri;ZLandroid/database/ContentObserver;)V",
            )
        }
    }
