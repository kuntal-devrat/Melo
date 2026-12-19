/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.ui

import app.crimera.patches.snapchat.COMPATIBILITY_SNAPCHAT
import app.crimera.patches.snapchat.core.spoofSignaturePatch
import app.crimera.patches.snapchat.prepend
import app.crimera.patches.snapchat.snapBytecodePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.bytecodePatch

private const val UI_CHAT = "Lapp/morphe/extension/snapchat/UiChatList;"
private const val EMPTY_DISPOSABLE = "Lio/reactivex/rxjava3/internal/disposables/EmptyDisposable;"

// 14.36.1.0: Ljow;->H(Lrow;)V (p0/p1 are v16/v17; both binder and model store root/data in field m0).
object ChatRowBindFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Lrow;"),
    custom = { method, classDef ->
        classDef.type == "Ljow;" && method.name == "H"
    },
)

// 14.36.1.0: Lge7;->start() (case 1 corresponds to Lknu;->u1 = HOVA_NAV_GENAI_BUTTON_ACTIVATOR).
object HovaGenAiActivatorFingerprint : Fingerprint(
    name = "start",
    returnType = "Lio/reactivex/rxjava3/disposables/Disposable;",
    parameters = listOf(),
    custom = { _, classDef ->
        classDef.type == "Lge7;"
    },
)

val chatRowHookPatch =
    bytecodePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        dependsOn(spoofSignaturePatch)
        extendWith("extensions/snapchat.mpe")

        execute {
            ChatRowBindFingerprint.method.prepend(
                """
                move-object/from16 v0, p0
                move-object/from16 v1, p1
                invoke-static {v0, v1}, $UI_CHAT->bind(Ljava/lang/Object;Ljava/lang/Object;)V
                """.trimIndent(),
            )
        }
    }

val hovaGenAiHookPatch =
    bytecodePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        dependsOn(spoofSignaturePatch)
        extendWith("extensions/snapchat.mpe")

        execute {
            HovaGenAiActivatorFingerprint.method.prepend(
                """
                iget v0, p0, Lge7;->a:I
                invoke-static {v0}, $UI_CHAT->shouldSkipHovaGenAi(I)Z
                move-result v0
                if-eqz v0, :meloneko_allow_hova_ai
                sget-object v0, $EMPTY_DISPOSABLE->a:$EMPTY_DISPOSABLE
                return-object v0
                :meloneko_allow_hova_ai
                nop
                """.trimIndent(),
            )
        }
    }

private fun enableRows(mask: Int) =
    ChatRowBindFingerprint.method.prepend(
        """
        const/4 v0, 0x$mask
        invoke-static {v0}, $UI_CHAT->enable(I)V
        """.trimIndent(),
    )

@Suppress("unused")
val hideMyAiPatch =
    snapBytecodePatch(
        name = "Hide My AI",
        description = "Hides My AI from the Chat list, top navigation bar, and camera CTA button.",
    ) {
        dependsOn(chatRowHookPatch, hovaGenAiHookPatch)
        execute { enableRows(1) }
    }

@Suppress("unused")
val hideTeamSnapchatPatch =
    snapBytecodePatch(
        name = "Hide Team Snapchat",
        description = "Hides the Team Snapchat row from the Chat list.",
    ) {
        dependsOn(chatRowHookPatch)
        execute { enableRows(2) }
    }
