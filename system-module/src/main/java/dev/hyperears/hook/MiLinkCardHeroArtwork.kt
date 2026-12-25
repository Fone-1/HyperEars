package dev.hyperears.hook

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import dev.hyperears.integration.HeadsetArtwork
import dev.hyperears.integration.HeadsetArtworkId
import dev.hyperears.presentation.NativeArtworkLoader
import java.lang.ref.WeakReference

/**
 * Loads bundled headset artwork into MiLink's `device_item` hero ImageView and restores the
 * original host drawable on unbind.
 */
internal object MiLinkCardHeroArtwork {
    private val loaderLock = Any()
    private var artworkLoader: NativeArtworkLoader? = null

    fun load(
        context: Context,
        artworkId: HeadsetArtworkId,
        fallbackId: HeadsetArtworkId = HeadsetArtwork.EARBUDS.headset,
    ): Drawable? = runCatching {
        val loader = synchronized(loaderLock) {
            artworkLoader ?: NativeArtworkLoader(context.applicationContext ?: context).also {
                artworkLoader = it
            }
        }
        loader.load(artworkId, fallbackId)
    }.onFailure {
        ModuleLog.warn(COMPONENT, "Card artwork ${artworkId.value} unavailable; keeping host image", it)
    }.getOrNull()

    fun attach(
        root: View,
        artworkId: HeadsetArtworkId,
        fallbackId: HeadsetArtworkId = HeadsetArtwork.EARBUDS.headset,
    ): Handle = Handle(
        heroRef = WeakReference(root.findMiLinkView("device_item") as? ImageView),
        customDrawable = load(root.context, artworkId, fallbackId),
    )

    internal class Handle(
        private val heroRef: WeakReference<ImageView>,
        private val customDrawable: Drawable?,
    ) {
        private var originalDrawable: Drawable? = heroRef.get()?.drawable

        fun apply() {
            val custom = customDrawable ?: return
            val hero = heroRef.get() ?: return
            if (hero.drawable !== custom) {
                originalDrawable = hero.drawable
                hero.setImageDrawable(custom)
            }
        }

        fun restore() {
            if (customDrawable != null) {
                heroRef.get()?.setImageDrawable(originalDrawable)
            }
        }
    }

    private const val COMPONENT = "MiLinkUi"
}
