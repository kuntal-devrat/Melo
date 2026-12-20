/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.crimera.patches.instagram.misc.ghostMode

import app.crimera.patches.instagram.misc.download.reserveFreeRegisters
import app.crimera.patches.instagram.misc.settings.settingsPatch
import app.crimera.patches.instagram.utils.Constants.COMPATIBILITY_INSTAGRAM
import app.crimera.patches.instagram.utils.Constants.PATCHES_DESCRIPTOR
import app.crimera.patches.instagram.utils.Constants.PREF_DESCRIPTOR
import app.crimera.patches.instagram.utils.Constants.USER_SESSION_CLASS
import app.crimera.patches.instagram.utils.enableSettings
import app.crimera.utils.changeFirstString
import app.crimera.utils.classNameToExtension
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val KEEP_READ_EXTENSION = "$PATCHES_DESCRIPTOR/dm/KeepChatsReadLocally;"

internal object GetStoreGetterClassNameFingerprint : Fingerprint(
    definingClass = KEEP_READ_EXTENSION,
    name = "getStoreGetterClassName",
)

internal object GetStoreGetterMethodNameFingerprint : Fingerprint(
    definingClass = KEEP_READ_EXTENSION,
    name = "getStoreGetterMethodName",
)

internal object GetStoreClassNameFingerprint : Fingerprint(
    definingClass = KEEP_READ_EXTENSION,
    name = "getStoreClassName",
)

internal object GetApplyLifecycleClassNameFingerprint : Fingerprint(
    definingClass = KEEP_READ_EXTENSION,
    name = "getApplyLifecycleClassName",
)

internal object GetApplyLifecycleMethodNameFingerprint : Fingerprint(
    definingClass = KEEP_READ_EXTENSION,
    name = "getApplyLifecycleMethodName",
)

private fun BytecodePatchContext.findApplyLifecycleMethod(seenMutationType: String): Method? {
    val matches = mutableListOf<Method>()
    classDefForEach { classDef ->
        for (m in classDef.methods) {
            if (!AccessFlags.STATIC.isSet(m.accessFlags)) continue
            if (m.returnType != "V") continue
            val params = m.parameterTypes
            if (params.size != 3) continue
            if (params[0].toString() != seenMutationType || params[2].toString() != "Ljava/lang/String;") continue
            val hasLifecycleString = m.implementation?.instructions?.any {
                it.opcode == Opcode.CONST_STRING &&
                    it.getReference<StringReference>()?.string == "Invalid lifecycleState: "
            } == true
            if (hasLifecycleString) matches.add(m)
        }
    }
    return matches.singleOrNull()
}

private fun BytecodePatchContext.findStoreGetterMethod(applyLifecycle: Method, storeType: String): MethodReference? {
    val matches = mutableSetOf<MethodReference>()
    classDefForEach { classDef ->
        for (m in classDef.methods) {
            val insns = m.implementation?.instructions?.toList() ?: continue
            val callsApply = insns.any {
                it.opcode == Opcode.INVOKE_STATIC &&
                    it.getReference<MethodReference>()?.let { ref ->
                        ref.definingClass == applyLifecycle.definingClass && ref.name == applyLifecycle.name
                    } == true
            }
            if (!callsApply) continue
            for (insn in insns) {
                if (insn.opcode != Opcode.INVOKE_STATIC) continue
                val ref = insn.getReference<MethodReference>() ?: continue
                if (ref.parameterTypes.size == 1 &&
                    ref.parameterTypes[0].toString() == USER_SESSION_CLASS &&
                    ref.returnType == storeType
                ) {
                    matches.add(ref)
                }
            }
        }
    }
    return matches.singleOrNull()
}

@Suppress("unused")
val viewDmAnonymouslyPatch =
    bytecodePatch(
        name = "View DMs anonymously",
        default = true,
    ) {
        dependsOn(settingsPatch)
        compatibleWith(COMPATIBILITY_INSTAGRAM)

        execute {
            val method = DMSeenFingerprint.method
            val insns = method.instructions.toList()
            val sendIndex = insns.indexOfLast { insn ->
                insn.opcode == Opcode.INVOKE_VIRTUAL &&
                    insn.getReference<MethodReference>()?.let { ref ->
                        ref.parameterTypes.size == 1 && ref.returnType == "Z"
                    } == true
            }

            var wiredLocalRead = false
            if (sendIndex >= 0 && insns[sendIndex] is FiveRegisterInstruction) {
                val mutationReg = (insns[sendIndex] as FiveRegisterInstruction).registerD
                val seenMutationType = insns.take(sendIndex)
                    .lastOrNull { insn ->
                        insn.opcode == Opcode.NEW_INSTANCE &&
                            insn is OneRegisterInstruction &&
                            insn.registerA == mutationReg
                    }
                    ?.getReference<TypeReference>()
                    ?.type

                val applyLifecycle = seenMutationType?.let { findApplyLifecycleMethod(it) }
                val storeType = applyLifecycle?.parameterTypes?.get(1)?.toString()
                val storeGetter = if (applyLifecycle != null && storeType != null) {
                    findStoreGetterMethod(applyLifecycle, storeType)
                } else {
                    null
                }

                if (applyLifecycle != null && storeType != null && storeGetter != null) {
                    GetStoreGetterClassNameFingerprint.changeFirstString(classNameToExtension(storeGetter.definingClass))
                    GetStoreGetterMethodNameFingerprint.changeFirstString(storeGetter.name)
                    GetStoreClassNameFingerprint.changeFirstString(classNameToExtension(storeType))
                    GetApplyLifecycleClassNameFingerprint.changeFirstString(classNameToExtension(applyLifecycle.definingClass))
                    GetApplyLifecycleMethodNameFingerprint.changeFirstString(applyLifecycle.name)

                    val (flagReg, sessionReg, mutArgReg) = method.reserveFreeRegisters(sendIndex, 3, 15)
                    method.addInstructions(
                        sendIndex,
                        """
                        invoke-static {}, $PREF_DESCRIPTOR->viewDmAnonymously()Z
                        move-result v$flagReg
                        if-eqz v$flagReg, :piko_send_seen
                        move-object/from16 v$sessionReg, p0
                        move-object/from16 v$mutArgReg, v$mutationReg
                        invoke-static {v$sessionReg, v$mutArgReg}, $KEEP_READ_EXTENSION->markReadLocally(${USER_SESSION_CLASS}Ljava/lang/Object;)V
                        return-void
                        """.trimIndent(),
                        ExternalLabel("piko_send_seen", method.getInstruction(sendIndex)),
                    )
                    wiredLocalRead = true
                }
            }

            if (wiredLocalRead) {
                method.addInstructions(
                    1,
                    """
                    invoke-static {}, $PREF_DESCRIPTOR->shouldSkipSeenImmediately()Z
                    move-result t0
                    if-eqz t0, :piko_continue
                    return-void
                    """.trimIndent(),
                    ExternalLabel("piko_continue", method.getInstruction(1)),
                )
                enableSettings("keepChatsReadLocally")
            } else {
                method.addInstructions(
                    1,
                    """
                    invoke-static {}, $PREF_DESCRIPTOR->viewDmAnonymously()Z
                    move-result t0
                    if-eqz t0, :piko_continue
                    return-void
                    """.trimIndent(),
                    ExternalLabel("piko_continue", method.getInstruction(1)),
                )
            }
            enableSettings("viewDmAnonymously")
        }
    }
