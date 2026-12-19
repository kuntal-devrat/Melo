/*
 * Ported from josselinonduty/morphe-patches (GPLv3) for Meloneko.
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.ads

import app.crimera.patches.snapchat.COMPATIBILITY_SNAPCHAT
import app.crimera.patches.snapchat.prepend
import app.crimera.patches.snapchat.removeUsesPermissions
import app.crimera.patches.snapchat.returnFalse
import app.crimera.patches.snapchat.snapBytecodePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.AccessFlags

private const val SINGLE = "Lio/reactivex/rxjava3/core/Single;"
private const val SINGLE_JUST = "Lio/reactivex/rxjava3/internal/operators/single/SingleJust;"

// 14.36.1.0: Lvn0;->b(Lbh0;Lw0j;)Z
object AdEnabledGateFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("L", "L"),
    strings = listOf("Ads:Gate:isAdEnabled"),
)

// 14.36.1.0: Lfo81;->a(Lrr8;)Lio/reactivex/rxjava3/core/Single;
object BlizzardUploadFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = SINGLE,
    parameters = listOf("L"),
    custom = { _, classDef -> AccessFlags.ABSTRACT.isSet(classDef.accessFlags) },
    filters =
        listOf(
            methodCall(definingClass = "Ljava/util/Set;", name = "isEmpty"),
            methodCall(
                definingClass = "Lio/reactivex/rxjava3/internal/operators/observable/ObservableFlatMapSingle;",
                name = "<init>",
            ),
        ),
)

// 14.36.1.0: Lqhj;->buildAdRequest
object ChatFeedAdRequestFingerprint : Fingerprint(
    name = "buildAdRequest",
    returnType = "V",
    parameters =
        listOf(
            "Lcom/snapchat/client/messaging/BuildAdRequestCallback;",
            "Lcom/snapchat/client/messaging/BuildAdRequestMetadata;",
        ),
    custom = { _, classDef -> !AccessFlags.ABSTRACT.isSet(classDef.accessFlags) },
)

private val removeAdIdPermissionsPatch =
    resourcePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        execute {
            document("AndroidManifest.xml").use {
                it.removeUsesPermissions(
                    setOf("com.google.android.gms.permission.AD_ID", "android.permission.ACCESS_ADSERVICES_AD_ID"),
                )
            }
        }
    }

@Suppress("unused")
val disableAdsPatch =
    snapBytecodePatch(
        name = "Disable ads",
        description = "Blocks ad insertion (including chat feed sponsored rows), Blizzard analytics uploads, and removes ad ID permissions.",
    ) {
        dependsOn(removeAdIdPermissionsPatch)

        execute {
            AdEnabledGateFingerprint.method.returnFalse()

            ChatFeedAdRequestFingerprint.method.prepend(
                """
                sget-object v0, Lcom/snapchat/client/messaging/CallbackStatus;->NOTFOUND:Lcom/snapchat/client/messaging/CallbackStatus;
                invoke-virtual {p1, v0}, Lcom/snapchat/client/messaging/BuildAdRequestCallback;->onError(Lcom/snapchat/client/messaging/CallbackStatus;)V
                return-void
                """.trimIndent(),
            )

            BlizzardUploadFingerprint.method.prepend(
                """
                new-instance v0, $SINGLE_JUST
                invoke-direct {v0, p1}, $SINGLE_JUST-><init>(Ljava/lang/Object;)V
                return-object v0
                """.trimIndent(),
            )
        }
    }
