/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.ui

import app.crimera.patches.snapchat.snapBytecodePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

// 14.36.1.0: Lz2h0;->accept (Lg6j0;->d()Z followed by move-result v4, SnapButtonView id 0x7f0b11bf).
object TabButtonFingerprint : Fingerprint(
    filters =
        listOf(
            methodCall(definingClass = "Lg6j0;", name = "d"),
            literal(0x7f0b11bf),
        ),
)

// 14.36.1.0: Lwsv;->invoke (Lcmg0;->c()Lio/reactivex/rxjava3/core/Observable;).
object TabLabelFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = listOf(methodCall(definingClass = "Lcmg0;", name = "c")),
)

@Suppress("unused")
val removeGamesTabPatch =
    snapBytecodePatch(
        name = "Remove Games tab",
        description = "Shows the plain Camera icon and label in the center tab instead of Games.",
    ) {
        execute {
            val present = TabButtonFingerprint.instructionMatches[0].index
            val moveResReg =
                (TabButtonFingerprint.method.implementation!!.instructions.elementAt(present + 1) as OneRegisterInstruction)
                    .registerA
            TabButtonFingerprint.method.replaceInstruction(present + 1, "const/4 v$moveResReg, 0x0")

            val label = TabLabelFingerprint.method
            val code = label.implementation!!.instructions.toList()
            val plugin = TabLabelFingerprint.instructionMatches[0].index
            val lookup =
                code.subList(0, plugin).indexOfLast {
                    it is ReferenceInstruction &&
                        (it.reference as? MethodReference)?.let { m ->
                            m.definingClass == "Ljava/util/Map;" && m.name == "get"
                        } == true
                }
            val blank =
                code.subList(plugin, code.size).indexOfFirst {
                    it is ReferenceInstruction && (it.reference as? StringReference)?.string == ""
                } + plugin
            check(lookup > 0 && blank > plugin) { "Camera label arm not found" }
            val lookupReg = (code[lookup + 1] as OneRegisterInstruction).registerA
            label.removeInstruction(blank)
            label.replaceInstruction(lookup + 1, "const/4 v$lookupReg, 0x0")
        }
    }
