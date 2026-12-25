package dev.hyperears.hook

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isNotEmpty
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.MiLinkCardPresentationId
import dev.hyperears.integration.ShokzOpenFit2PlusAdapter
import dev.hyperears.localization.cardText
import java.lang.ref.WeakReference

/**
 * Customizes MiLink's native headset card for OpenFit 2+ by Shokz:
 * - hides the native volume slider and contracts portrait card height via [hidesVolumeControl];
 * - relabels MiLink's two-option spatial-audio card to Dolby Audio (`杜比音效` / `开启` / `关闭`);
 * - applies the bundled OpenFit 2+ earbud illustration to `device_item`.
 *
 * Every host view mutation is restored on unbind.
 */
internal object ShokzOpenFit2PlusMiLinkCardAdapter : MiLinkCardAdapter {
    override val presentationId: MiLinkCardPresentationId = ShokzOpenFit2PlusAdapter.PRESENTATION_ID
    override val hidesVolumeControl: Boolean = true

    private fun findSpatialOnLabel(root: View): TextView? {
        val selectCard = root.findMiLinkView("mi_audio_effect_select_card") as? ViewGroup
        val firstChoice = selectCard?.takeIf { it.isNotEmpty() }?.getChildAt(0)
        val selectLabel = firstChoice?.findMiLinkView("tools_text") as? TextView
        if (selectLabel != null) return selectLabel
        return root.findMiLinkView("immersive_sound")?.findMiLinkView("anc_title") as? TextView
    }

    override fun bind(
        root: View,
        address: String,
        environment: MiLinkCardEnvironment,
    ): MiLinkCardBinding {
        val heroArtwork = MiLinkCardHeroArtwork.attach(
            root,
            ShokzOpenFit2PlusAdapter.ARTWORK.headset,
        )
        val dolbyTitle = cardText("dolby_audio")
        val dolbyOnLabel = cardText("dolby_audio_on")

        val binding = Binding(
            root = root,
            environment = environment,
            heroArtwork = heroArtwork,
            dolbyTitle = dolbyTitle,
            dolbyOnLabel = dolbyOnLabel,
        )
        binding.apply()
        return binding
    }

    private class Binding(
        root: View,
        private val environment: MiLinkCardEnvironment,
        private val heroArtwork: MiLinkCardHeroArtwork.Handle,
        private val dolbyTitle: String,
        private val dolbyOnLabel: String,
    ) : MiLinkCardBinding {
        private val rootRef = WeakReference(root)
        private val titleRef = WeakReference(root.findMiLinkView("mi_audio_effect_card_text") as? TextView)
        private val onLabelRef = WeakReference(findSpatialOnLabel(root))

        private var originalTitle: CharSequence? = titleRef.get()?.text
        private var originalOnLabel: CharSequence? = onLabelRef.get()?.text

        fun apply() {
            val root = rootRef.get() ?: return
            if (MiLinkVolumeSectionVisibility.hide(root)) {
                environment.onVolumeVisibilityChanged(root)
            }
            heroArtwork.apply()
            applyLabels()
        }

        override fun render(state: EarbudState) {
            apply()
        }

        private fun applyLabels() {
            val title = titleRef.get()
            if (title != null && title.text != dolbyTitle) {
                originalTitle = title.text
                title.text = dolbyTitle
            }
            val onLabel = onLabelRef.get()
            if (onLabel != null && onLabel.text != dolbyOnLabel) {
                originalOnLabel = onLabel.text
                onLabel.text = dolbyOnLabel
            }
        }

        override fun unbind() {
            val root = rootRef.get()
            if (root != null && MiLinkVolumeSectionVisibility.restore(root)) {
                environment.onVolumeVisibilityChanged(root)
            }
            heroArtwork.restore()
            titleRef.get()?.text = originalTitle
            onLabelRef.get()?.text = originalOnLabel
        }
    }
}
