package dev.hyperears.hook

import android.view.View
import androidx.core.view.isGone
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.MiLinkCardPresentationId
import dev.hyperears.integration.SennheiserEarbudAdapter
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Tracks and toggles MiLink's native volume slider section with clean restoration. */
internal object MiLinkVolumeSectionVisibility {
    private val lock = Any()
    private val originalVisibilities = WeakHashMap<View, Int>()

    fun hide(root: View): Boolean {
        val section = root.findMiLinkVolumeSection() ?: return false
        synchronized(lock) {
            originalVisibilities.putIfAbsent(root, section.visibility)
        }
        if (section.isGone) return false
        section.visibility = View.GONE
        return true
    }

    fun restore(root: View): Boolean {
        val original = synchronized(lock) {
            originalVisibilities.remove(root)
        } ?: return false
        val section = root.findMiLinkVolumeSection() ?: return false
        if (section.visibility == original) return false
        section.visibility = original
        return true
    }
}

/**
 * Customizes MiLink's native headset card for Sennheiser MOMENTUM TW 5:
 * - hides the native volume slider row and contracts portrait card height via [hidesVolumeControl];
 * - applies the bundled MOMENTUM TW 5 earbud illustration to `device_item`, restoring the host
 *   drawable on unbind.
 */
internal object SennheiserMomentumTw5MiLinkCardAdapter : MiLinkCardAdapter {
    override val presentationId = MiLinkCardPresentationId(
        SennheiserEarbudAdapter.MOMENTUM_TW_5_PRESENTATION_ID,
    )
    override val hidesVolumeControl: Boolean = true

    override fun bind(
        root: View,
        address: String,
        environment: MiLinkCardEnvironment,
    ): MiLinkCardBinding {
        val rootRef = WeakReference(root)
        val heroArtwork = MiLinkCardHeroArtwork.attach(
            root,
            SennheiserEarbudAdapter.MOMENTUM_TW_5_ARTWORK.headset,
        )
        fun apply() {
            val view = rootRef.get() ?: return
            if (MiLinkVolumeSectionVisibility.hide(view)) {
                environment.onVolumeVisibilityChanged(view)
            }
            heroArtwork.apply()
        }
        apply()
        return object : MiLinkCardBinding {
            override fun render(state: EarbudState) {
                apply()
            }

            override fun unbind() {
                val view = rootRef.get()
                if (view != null && MiLinkVolumeSectionVisibility.restore(view)) {
                    environment.onVolumeVisibilityChanged(view)
                }
                heroArtwork.restore()
            }
        }
    }
}
