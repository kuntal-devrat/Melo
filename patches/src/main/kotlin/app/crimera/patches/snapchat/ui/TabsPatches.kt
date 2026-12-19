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
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.bytecodePatch

private const val UI_TABS = "Lapp/morphe/extension/snapchat/UiTabs;"

// 14.36.1.0: Letv;->f()Ljava/util/List; (tab spec class Ljmg0;, lazy holder Lnt41;->getValue()).
object TabListFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters =
        listOf(
            methodCall(definingClass = "Lnt41;", name = "getValue"),
        ),
    custom = { _, classDef ->
        val returnsTabSpec = { name: String ->
            classDef.methods.any { it.name == name && it.returnType == "Ljmg0;" }
        }
        returnsTabSpec("m") && returnsTabSpec("o")
    },
)

val tabListHookPatch =
    bytecodePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        dependsOn(spoofSignaturePatch)
        extendWith("extensions/snapchat.mpe")

        execute {
            val method = TabListFingerprint.method
            val last = method.implementation!!.instructions.count() - 1
            method.addInstructions(
                last,
                """
                invoke-static {v0}, $UI_TABS->filter(Ljava/util/List;)Ljava/util/List;
                move-result-object v0
                """.trimIndent(),
            )
        }
    }

private fun hideTabs(mask: Int) =
    TabListFingerprint.method.prepend(
        """
        const/4 v0, 0x$mask
        invoke-static {v0}, $UI_TABS->hide(I)V
        """.trimIndent(),
    )

@Suppress("unused")
val removeMapTabPatch =
    snapBytecodePatch(
        name = "Remove Map tab",
        description = "Removes the Map tab from the tab bar.",
    ) {
        dependsOn(tabListHookPatch)
        execute { hideTabs(1) }
    }

@Suppress("unused")
val removeStoriesTabPatch =
    snapBytecodePatch(
        name = "Remove Stories tab",
        description = "Removes the Stories tab from the tab bar.",
    ) {
        dependsOn(tabListHookPatch)
        execute { hideTabs(2) }
    }

@Suppress("unused")
val removeSpotlightTabPatch =
    snapBytecodePatch(
        name = "Remove Spotlight tab",
        description = "Removes the Spotlight tab from the tab bar.",
    ) {
        dependsOn(tabListHookPatch)
        execute { hideTabs(4) }
    }
