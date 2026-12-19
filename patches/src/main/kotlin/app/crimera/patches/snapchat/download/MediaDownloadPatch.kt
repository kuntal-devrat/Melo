/*
 * Meloneko Snapchat 1-click media download patch (Spotlight, Stories, and Snaps).
 * See the included NOTICE file for GPLv3 §7(b) terms.
 */

package app.crimera.patches.snapchat.download

import app.crimera.patches.snapchat.COMPATIBILITY_SNAPCHAT
import app.crimera.patches.snapchat.core.spoofSignaturePatch
import app.crimera.patches.snapchat.prepend
import app.crimera.patches.snapchat.snapBytecodePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.resourcePatch
import org.w3c.dom.Element

private const val MEDIA_SAVER = "Lapp/morphe/extension/snapchat/SnapchatMediaSaver;"
private const val META_DOWNLOADS = "app.morphe.extension.snapchat.media_downloads"

// 14.36.1.0: Lcom/snap/opera/shared/view/TextureVideoViewPlayer;->i(Ljava/util/List;Z)V
object VideoPlayerSourcesFingerprint : Fingerprint(
    name = "i",
    returnType = "V",
    parameters = listOf("Ljava/util/List;", "Z"),
    custom = { _, classDef ->
        classDef.type == "Lcom/snap/opera/shared/view/TextureVideoViewPlayer;"
    },
)

private val mediaDownloadsMetaPatch =
    resourcePatch {
        compatibleWith(COMPATIBILITY_SNAPCHAT)
        dependsOn(spoofSignaturePatch)
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val app = manifest.getElementsByTagName("application").item(0) as Element
                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", META_DOWNLOADS)
                meta.setAttribute("android:value", "true")
                app.appendChild(meta)
            }
        }
    }

@Suppress("unused")
val mediaDownloadPatch =
    snapBytecodePatch(
        name = "Download media",
        description = "Adds a 1-click download button to save Spotlight videos, Stories, and Snaps locally to Gallery without notifying. Higher account/DMCA risk on private Snaps.",
        default = true,
    ) {
        dependsOn(mediaDownloadsMetaPatch)
        extendWith("extensions/snapchat.mpe")

        execute {
            VideoPlayerSourcesFingerprint.method.prepend(
                """
                invoke-static {p0, p1}, $MEDIA_SAVER->onVideoSources(Ljava/lang/Object;Ljava/util/List;)V
                """.trimIndent(),
            )
        }
    }
