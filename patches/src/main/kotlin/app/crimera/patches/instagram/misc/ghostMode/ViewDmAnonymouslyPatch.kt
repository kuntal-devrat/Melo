/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 * Copyright 2026 HushGram contributors <https://github.com/SysAdminDoc/HushGram>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.crimera.patches.instagram.misc.ghostMode

import app.crimera.patches.instagram.entity.directItem.DirectThreadKeyToStringFingerprint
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
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.Reference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val KEEP_READ_EXTENSION = "$PATCHES_DESCRIPTOR/dm/KeepChatsReadLocally;"
private const val DIRECT_THREAD_KEY = "Lcom/instagram/model/direct/DirectThreadKey;"
private const val STRING_TYPE = "Ljava/lang/String;"
private const val MAX_ITEM_CHAIN_DEPTH = 6

private val IGET_OPCODES = setOf(
    Opcode.IGET, Opcode.IGET_WIDE, Opcode.IGET_OBJECT, Opcode.IGET_BOOLEAN,
    Opcode.IGET_BYTE, Opcode.IGET_CHAR, Opcode.IGET_SHORT,
)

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

internal object GetThreadIdBridgeFingerprint : Fingerprint(
    definingClass = KEEP_READ_EXTENSION,
    name = "getThreadId",
)

internal object GetNewestMessageIdBridgeFingerprint : Fingerprint(
    definingClass = KEEP_READ_EXTENSION,
    name = "getNewestMessageId",
)

private fun Method.paramList(): List<String> = parameterTypes.map(CharSequence::toString)

private fun Method.localCount(): Int {
    val impl = implementation ?: return 0
    val paramRegs = parameterTypes.sumOf {
        when (it.toString()) {
            "J", "D" -> 2
            else -> 1
        }
    } + if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    return impl.registerCount - paramRegs
}

private fun Instruction.writesReg(reg: Int): Boolean {
    val dest = (this as? OneRegisterInstruction)?.registerA ?: return false
    return opcode.setsRegister() && (dest == reg || opcode.setsWideRegister() && dest + 1 == reg)
}

private fun BytecodePatchContext.findApplyLifecycleMethod(seenMutationType: String): Method? {
    val matches = mutableListOf<Method>()
    classDefForEach { classDef ->
        for (m in classDef.methods) {
            if (!AccessFlags.STATIC.isSet(m.accessFlags) || m.returnType != "V") continue
            val params = m.paramList()
            if (params.size != 3 || params[0] != seenMutationType || params[2] != STRING_TYPE) continue
            val hasLifecycleString = m.implementation?.instructions?.any {
                it.opcode == Opcode.CONST_STRING &&
                    it.getReference<StringReference>()?.string == "Invalid lifecycleState: "
            } == true
            if (hasLifecycleString) matches.add(m)
        }
    }
    return matches.singleOrNull()
}

private fun BytecodePatchContext.findStoreGetterMethod(
    applyLifecycle: Method,
    storeType: String,
): MethodReference? {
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

private data class ReadHereTargets(
    val summaryType: String,
    val unreadMethod: Method,
    val seenMethod: Method,
    val threadKeyMethod: Method,
    val threadIdField: FieldReference,
    val newestItemChain: List<FieldReference>,
    val flagMethods: List<MethodReference>,
)

private fun lockedGetterRefs(getter: Method, holderField: FieldReference): List<String>? {
    val code = getter.implementation?.instructions?.toList() ?: return null
    if (code.size < 4 || code[0].opcode != Opcode.IGET_OBJECT) return null
    if (code[0].getReference<FieldReference>() != holderField) return null
    val self = getter.localCount()
    val held = (code[0] as TwoRegisterInstruction).registerA
    if ((code[0] as TwoRegisterInstruction).registerB != self) return null
    if (code[1].opcode != Opcode.MONITOR_ENTER || (code[1] as OneRegisterInstruction).registerA != held) {
        return null
    }
    val exit = code.indices.firstOrNull {
        code[it].opcode == Opcode.MONITOR_EXIT && (code[it] as OneRegisterInstruction).registerA == held
    } ?: return null
    if (exit < 3 || code.getOrNull(exit + 1)?.opcode != Opcode.RETURN) return null
    return code.subList(2, exit).mapNotNull { it.getReference<Reference>()?.toString() }
}

private fun traceNewestItemChain(
    method: Method,
    code: List<Instruction>,
    callIndex: Int,
    itemReg: Int,
): List<FieldReference>? {
    val self = method.localCount()
    val chain = ArrayDeque<FieldReference>()
    var use = callIndex
    var held = itemReg
    while (held != self) {
        if (chain.size == MAX_ITEM_CHAIN_DEPTH) return null
        val read = (use - 1 downTo 0).firstOrNull { code[it].writesReg(held) } ?: return null
        val field = code[read].getReference<FieldReference>() ?: return null
        if (code[read].opcode != Opcode.IGET_OBJECT) return null
        chain.addFirst(field)
        use = read
        held = (code[read] as TwoRegisterInstruction).registerB
    }
    if (chain.isEmpty() || chain.first().definingClass != method.definingClass || chain.last().type != STRING_TYPE) {
        return null
    }
    return chain.toList()
}

private fun BytecodePatchContext.findReadHereTargets(
    applyLifecycle: Method,
    storeType: String,
): ReadHereTargets? {
    val threadIdField = DirectThreadKeyToStringFingerprint.matchOrNull()
        ?.instructionMatches?.firstOrNull()?.fieldReference ?: return null
    if (threadIdField.definingClass != DIRECT_THREAD_KEY || threadIdField.type != STRING_TYPE) return null

    // Find the thread summary interface passed to DirectThreadStore.EmM(summary, seenMarker, String).
    val chatInterface = applyLifecycle.implementation?.instructions
        ?.firstOrNull { insn ->
            insn.opcode == Opcode.INVOKE_INTERFACE &&
                insn.getReference<MethodReference>()?.let { ref ->
                    ref.definingClass == storeType && ref.parameterTypes.size == 3 &&
                        ref.parameterTypes[2].toString() == STRING_TYPE
                } == true
        }
        ?.getReference<MethodReference>()
        ?.parameterTypes?.firstOrNull()?.toString() ?: return null

    val allClasses = mutableListOf<ClassDef>()
    classDefForEach { allClasses.add(it) }
    val kinds = mutableSetOf(chatInterface)
    while (true) {
        val more = allClasses.filter {
            AccessFlags.INTERFACE.isSet(it.accessFlags) &&
                it.type !in kinds && it.interfaces.any(kinds::contains)
        }
        if (more.isEmpty()) break
        more.mapTo(kinds) { it.type }
    }

    val summaryClass = allClasses.filter { cls ->
        !AccessFlags.INTERFACE.isSet(cls.accessFlags) &&
            !AccessFlags.ABSTRACT.isSet(cls.accessFlags) &&
            !cls.type.startsWith("Lapp/morphe/extension/") &&
            cls.interfaces.any(kinds::contains) &&
            cls.methods.any { !AccessFlags.STATIC.isSet(it.accessFlags) && it.paramList() == listOf(USER_SESSION_CLASS) && it.returnType == "Z" } &&
            cls.methods.any { !AccessFlags.STATIC.isSet(it.accessFlags) && it.paramList() == listOf(STRING_TYPE, STRING_TYPE, STRING_TYPE) && it.returnType == "Z" } &&
            cls.methods.any { !AccessFlags.STATIC.isSet(it.accessFlags) && it.paramList().isEmpty() && it.returnType == DIRECT_THREAD_KEY }
    }.singleOrNull() ?: return null

    val unreadMethod = summaryClass.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null &&
            it.paramList() == listOf(USER_SESSION_CLASS) && it.returnType == "Z"
    } ?: return null
    val unreadCode = unreadMethod.implementation?.instructions?.toList() ?: return null
    val self = unreadMethod.localCount()
    if (self < 2) return null

    val compareIndex = unreadCode.indices.singleOrNull { at ->
        unreadCode[at].opcode == Opcode.INVOKE_VIRTUAL &&
            unreadCode[at].getReference<MethodReference>()?.let { ref ->
                ref.definingClass == summaryClass.type &&
                    ref.parameterTypes.map(CharSequence::toString) == listOf(STRING_TYPE, STRING_TYPE, STRING_TYPE) &&
                    ref.returnType == "Z"
            } == true
    } ?: return null
    val seenRef = unreadCode[compareIndex].getReference<MethodReference>() ?: return null
    val seenMethod = summaryClass.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null &&
            it.name == seenRef.name && it.paramList() == listOf(STRING_TYPE, STRING_TYPE, STRING_TYPE) &&
            it.returnType == "Z"
    } ?: return null
    if (seenMethod.localCount() < 3) return null

    val itemReg = (unreadCode[compareIndex] as FiveRegisterInstruction).registerE
    val newestItemChain = traceNewestItemChain(unreadMethod, unreadCode, compareIndex, itemReg) ?: return null

    // Verify all bridge fields/methods are public.
    val threadKeyMethod = summaryClass.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.paramList().isEmpty() && it.returnType == DIRECT_THREAD_KEY
    } ?: return null
    if (!AccessFlags.PUBLIC.isSet(threadKeyMethod.accessFlags)) return null
    for (field in newestItemChain) {
        val owner = classDefByOrNull(field.definingClass) ?: return null
        val def = owner.fields.firstOrNull { it.name == field.name && it.type == field.type } ?: return null
        if (!AccessFlags.PUBLIC.isSet(def.accessFlags)) return null
    }

    // Collect direct flag calls (e.g., E6h) and inlined locked-body getters (e.g., E6i, EOQ)
    // checked before newestItem so manual Mark as unread and pending visual items still show unread.
    val directFlags = unreadCode.indices.take(compareIndex).mapNotNull { at ->
        val insn = unreadCode[at]
        if (insn.opcode != Opcode.INVOKE_VIRTUAL) return@mapNotNull null
        if ((insn as FiveRegisterInstruction).registerC != self) return@mapNotNull null
        val ref = insn.getReference<MethodReference>() ?: return@mapNotNull null
        if (ref.definingClass == summaryClass.type && ref.parameterTypes.isEmpty() && ref.returnType == "Z") ref else null
    }

    val stop = unreadCode.indices.take(compareIndex)
        .firstOrNull { unreadCode[it].getReference<FieldReference>() in newestItemChain.drop(1) }
        ?: compareIndex
    val holderReads = unreadCode.indices.take(stop).filter {
        unreadCode[it].opcode == Opcode.IGET_OBJECT &&
            (unreadCode[it] as TwoRegisterInstruction).registerB == self
    }
    val inlinedFlags = when (holderReads.size) {
        0 -> emptyList()
        1 -> {
            val loadAt = holderReads.first()
            val holderField = unreadCode[loadAt].getReference<FieldReference>() ?: return null
            val holderReg = (unreadCode[loadAt] as OneRegisterInstruction).registerA
            val getters = summaryClass.methods.filter {
                !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null &&
                    it.paramList().isEmpty() && it.returnType == "Z"
            }.mapNotNull { getter -> lockedGetterRefs(getter, holderField)?.let { getter to it } }

            fun Instruction.readsHolder() =
                opcode in IGET_OPCODES && (this as TwoRegisterInstruction).registerB == holderReg
            fun Instruction.asksSummary() =
                opcode == Opcode.INVOKE_VIRTUAL &&
                    (this as FiveRegisterInstruction).registerC == self &&
                    getReference<MethodReference>()?.definingClass == summaryClass.type

            (loadAt + 1 until stop).filter { unreadCode[it].readsHolder() }.map { start ->
                val end = (start + 1 until stop).firstOrNull {
                    unreadCode[it].readsHolder() || unreadCode[it].asksSummary()
                } ?: stop
                val refs = unreadCode.subList(start, end).mapNotNull { it.getReference<Reference>()?.toString() }
                // Fail discovery rather than silently omitting an unmatched or ambiguous unread predicate.
                getters.singleOrNull { it.second == refs }?.first ?: return null
            }
        }
        else -> return null
    }

    val flagMethods = (directFlags + inlinedFlags).distinctBy { it.name }
    if (flagMethods.isEmpty()) return null
    for (flag in flagMethods) {
        val def = summaryClass.methods.firstOrNull {
            it.name == flag.name && it.parameterTypes.isEmpty() && it.returnType == "Z"
        } ?: return null
        if (!AccessFlags.PUBLIC.isSet(def.accessFlags)) return null
    }

    return ReadHereTargets(
        summaryType = summaryClass.type,
        unreadMethod = unreadMethod,
        seenMethod = seenMethod,
        threadKeyMethod = threadKeyMethod,
        threadIdField = threadIdField,
        newestItemChain = newestItemChain,
        flagMethods = flagMethods,
    )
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
                val readHere = if (applyLifecycle != null && storeType != null) {
                    findReadHereTargets(applyLifecycle, storeType)
                } else {
                    null
                }

                if (applyLifecycle != null && storeType != null && storeGetter != null && readHere != null) {
                    GetStoreGetterClassNameFingerprint.changeFirstString(classNameToExtension(storeGetter.definingClass))
                    GetStoreGetterMethodNameFingerprint.changeFirstString(storeGetter.name)
                    GetStoreClassNameFingerprint.changeFirstString(classNameToExtension(storeType))
                    GetApplyLifecycleClassNameFingerprint.changeFirstString(classNameToExtension(applyLifecycle.definingClass))
                    GetApplyLifecycleMethodNameFingerprint.changeFirstString(applyLifecycle.name)

                    // Wire zero-reflection bridge readers for threadId and newestMessageId on the summary.
                    GetThreadIdBridgeFingerprint.method.addInstructions(
                        0,
                        """
                        check-cast p0, ${readHere.summaryType}
                        invoke-virtual {p0}, ${readHere.summaryType}->${readHere.threadKeyMethod.name}()$DIRECT_THREAD_KEY
                        move-result-object p0
                        if-eqz p0, :piko_no_key
                        iget-object p0, p0, ${readHere.threadIdField}
                        return-object p0
                        :piko_no_key
                        const/4 p0, 0x0
                        return-object p0
                        """.trimIndent(),
                    )
                    val chainChecks = readHere.newestItemChain.dropLast(1).joinToString("\n") {
                        "iget-object p0, p0, $it\nif-eqz p0, :piko_no_item"
                    }
                    GetNewestMessageIdBridgeFingerprint.method.addInstructions(
                        0,
                        """
                        check-cast p0, ${readHere.summaryType}
                        $chainChecks
                        iget-object p0, p0, ${readHere.newestItemChain.last()}
                        return-object p0
                        :piko_no_item
                        const/4 p0, 0x0
                        return-object p0
                        """.trimIndent(),
                    )

                    // Hook summary's unread(UserSession)Z so locally read chats stay read after refresh/restart,
                    // while still respecting manual Mark as unread and pending visual-item flags.
                    val mutableSummary = mutableClassDefBy(readHere.summaryType)
                    val mutableUnread = mutableSummary.methods.single {
                        it.name == readHere.unreadMethod.name &&
                            it.paramList() == readHere.unreadMethod.paramList() &&
                            it.returnType == "Z"
                    }
                    val flagChecks = readHere.flagMethods.joinToString("\n") { flag ->
                        """
                        invoke-virtual {v0}, ${flag.definingClass}->${flag.name}()Z
                        move-result v1
                        if-nez v1, :piko_instagram_unread
                        """.trimIndent()
                    }
                    mutableUnread.addInstructions(
                        0,
                        """
                        move-object/from16 v0, p0
                        move-object/from16 v1, p1
                        invoke-static {v0, v1}, $KEEP_READ_EXTENSION->isReadHere(Ljava/lang/Object;Ljava/lang/Object;)Z
                        move-result v1
                        if-eqz v1, :piko_instagram_unread
                        $flagChecks
                        const/4 v0, 0x0
                        return v0
                        """.trimIndent(),
                        ExternalLabel("piko_instagram_unread", mutableUnread.getInstruction(0)),
                    )

                    // Hook summary's seen(accountId, itemId, senderId)Z so sync-filled unseen items
                    // matching a locally read message don't flip the row back to unread.
                    val mutableSeen = mutableSummary.methods.single {
                        it.name == readHere.seenMethod.name &&
                            it.paramList() == readHere.seenMethod.paramList() &&
                            it.returnType == "Z"
                    }
                    mutableSeen.addInstructions(
                        0,
                        """
                        move-object/from16 v0, p0
                        move-object/from16 v1, p1
                        move-object/from16 v2, p2
                        invoke-static {v0, v1, v2}, $KEEP_READ_EXTENSION->isSeenHere(Ljava/lang/Object;$STRING_TYPE$STRING_TYPE)Z
                        move-result v0
                        if-eqz v0, :piko_instagram_seen
                        return v0
                        """.trimIndent(),
                        ExternalLabel("piko_instagram_seen", mutableSeen.getInstruction(0)),
                    )

                    val regs = method.reserveFreeRegisters(sendIndex, 5, 15)
                    val rFlag = regs[0]
                    val rSession = regs[1]
                    val rMut = regs[2]
                    val rThread = regs[3]
                    val rMsg = regs[4]
                    method.addInstructions(
                        sendIndex,
                        """
                        invoke-static {}, $PREF_DESCRIPTOR->viewDmAnonymously()Z
                        move-result v$rFlag
                        if-eqz v$rFlag, :piko_send_seen
                        move-object/from16 v$rSession, p0
                        move-object/from16 v$rMut, v$mutationReg
                        move-object/from16 v$rThread, p2
                        move-object/from16 v$rMsg, p3
                        invoke-static {v$rSession, v$rMut, v$rThread, v$rMsg}, $KEEP_READ_EXTENSION->markReadLocally(${USER_SESSION_CLASS}Ljava/lang/Object;$STRING_TYPE$STRING_TYPE)V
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
