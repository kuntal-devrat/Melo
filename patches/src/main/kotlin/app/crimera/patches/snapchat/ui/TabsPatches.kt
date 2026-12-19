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

// 14.36.1.0: Lppg0;->m(Lang0;Lpko;Lwij0;)V commits deck navigation; Lang0;->c() is destination Lsi90;.
object DeckNavigateFingerprint : Fingerprint(
    name = "m",
    returnType = "V",
    parameters = listOf("Lang0;", "Lpko;", "Lwij0;"),
    custom = { _, classDef ->
        classDef.type == "Lppg0;"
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

            DeckNavigateFingerprint.method.prepend(
                """
                invoke-virtual {p1}, Lang0;->c()Lsi90;
                move-result-object v0
                invoke-static {v0}, $UI_TABS->isHiddenPage(Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :meloneko_allow_nav
                return-void
                :meloneko_allow_nav
                nop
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
        description = "Removes the Map tab from the tab bar and blocks swiping to it.",
    ) {
        dependsOn(tabListHookPatch)
        execute { hideTabs(1) }
    }

@Suppress("unused")
val removeStoriesTabPatch =
    snapBytecodePatch(
        name = "Remove Stories tab",
        description = "Removes the Stories tab from the tab bar and blocks swiping to it.",
    ) {
        dependsOn(tabListHookPatch)
        execute { hideTabs(2) }
    }

@Suppress("unused")
val removeSpotlightTabPatch =
    snapBytecodePatch(
        name = "Remove Spotlight tab",
        description = "Removes the Spotlight tab from the tab bar and blocks swiping to it.",
    ) {
        dependsOn(tabListHookPatch)
        execute { hideTabs(4) }
    }
