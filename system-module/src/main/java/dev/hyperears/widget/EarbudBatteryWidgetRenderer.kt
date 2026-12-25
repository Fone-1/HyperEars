package dev.hyperears.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import dev.hyperears.MainActivity
import dev.hyperears.R

internal object EarbudBatteryWidgetRenderer {
    private data class SlotViewIds(
        val containerId: Int,
        val ringId: Int,
        val iconId: Int,
        val boltId: Int,
        val percentId: Int,
        val labelId: Int,
    )

    private val slotViews = listOf(
        SlotViewIds(
            containerId = R.id.slot_1_container,
            ringId = R.id.ring_1,
            iconId = R.id.icon_1,
            boltId = R.id.bolt_1,
            percentId = R.id.percent_1,
            labelId = R.id.label_1,
        ),
        SlotViewIds(
            containerId = R.id.slot_2_container,
            ringId = R.id.ring_2,
            iconId = R.id.icon_2,
            boltId = R.id.bolt_2,
            percentId = R.id.percent_2,
            labelId = R.id.label_2,
        ),
        SlotViewIds(
            containerId = R.id.slot_3_container,
            ringId = R.id.ring_3,
            iconId = R.id.icon_3,
            boltId = R.id.bolt_3,
            percentId = R.id.percent_3,
            labelId = R.id.label_3,
        ),
    )

    private val STRIP_SIZE = SizeF(110f, 56f)
    private val COMPACT_SIZE = SizeF(110f, 110f)
    private val MEDIUM_SIZE = SizeF(220f, 110f)

    fun render(context: Context, state: EarbudBatteryWidgetState): RemoteViews {
        val density = context.resources.displayMetrics.density
        val strip = buildLayout(context, R.layout.widget_battery_strip, ringSizeDp = 36, state, density, showCachedSuffix = false)
        val compact = buildLayout(context, R.layout.widget_battery_compact, ringSizeDp = 42, state, density, showCachedSuffix = false)
        val medium = buildLayout(context, R.layout.widget_battery_medium, ringSizeDp = 62, state, density, showCachedSuffix = true)
        return RemoteViews(
            mapOf(
                STRIP_SIZE to strip,
                COMPACT_SIZE to compact,
                MEDIUM_SIZE to medium,
            ),
        )
    }

    private fun buildLayout(
        context: Context,
        layoutId: Int,
        ringSizeDp: Int,
        state: EarbudBatteryWidgetState,
        density: Float,
        showCachedSuffix: Boolean,
    ): RemoteViews = RemoteViews(context.packageName, layoutId).apply {
        val title = if (state.connected) {
            state.deviceName?.takeIf(String::isNotBlank) ?: context.getString(R.string.connected)
        } else {
            context.getString(R.string.not_connected)
        }
        setTextViewText(R.id.widget_device_name, title)
        setImageViewResource(
            R.id.widget_status_dot,
            if (state.connected) R.drawable.widget_status_dot_connected
            else R.drawable.widget_status_dot_disconnected,
        )
        setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
        setOnClickPendingIntent(R.id.widget_refresh_button, refreshIntent(context))

        slotViews.forEachIndexed { index, ids ->
            val slot = state.slots.getOrNull(index)
            if (slot == null) {
                setViewVisibility(ids.containerId, View.GONE)
                return@forEachIndexed
            }
            setViewVisibility(ids.containerId, View.VISIBLE)
            val ring = BatteryRingBitmapFactory.render(
                density = density,
                sizeDp = ringSizeDp,
                percent = slot.percent,
                charging = slot.charging,
                cached = slot.cached,
            )
            setImageViewBitmap(ids.ringId, ring)
            setImageViewResource(ids.iconId, slot.kind.iconRes())
            setColorStateList(
                ids.iconId,
                "setImageTintList",
                if (slot.percent != null) R.color.widget_icon_primary else R.color.widget_icon_muted,
            )
            setViewVisibility(ids.boltId, if (slot.charging) View.VISIBLE else View.GONE)
            setTextViewText(ids.percentId, slot.percent?.let { "$it%" } ?: "—")
            setTextViewText(ids.labelId, slot.formatLabel(context, showCachedSuffix))
        }
    }

    private fun WidgetSlotKind.iconRes(): Int = when (this) {
        WidgetSlotKind.LEFT_EARBUD -> R.drawable.ic_widget_earbud_left
        WidgetSlotKind.RIGHT_EARBUD -> R.drawable.ic_widget_earbud_right
        WidgetSlotKind.CHARGING_CASE -> R.drawable.ic_widget_charging_case
        WidgetSlotKind.HEADSET -> R.drawable.ic_widget_headphones
    }

    private fun WidgetBatterySlot.formatLabel(
        context: Context,
        showCachedSuffix: Boolean,
    ): String {
        val base = context.getString(
            when (kind) {
                WidgetSlotKind.LEFT_EARBUD -> R.string.left_earbud
                WidgetSlotKind.RIGHT_EARBUD -> R.string.right_earbud
                WidgetSlotKind.CHARGING_CASE -> R.string.charging_case
                WidgetSlotKind.HEADSET -> R.string.device
            },
        )
        return when {
            !cached -> base
            showCachedSuffix -> base + context.getString(R.string.cached)
            else -> "$base*"
        }
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun refreshIntent(context: Context): PendingIntent {
        val intent = Intent(EarbudBatteryWidgetProvider.ACTION_WIDGET_REFRESH)
            .setClass(context, EarbudBatteryWidgetProvider::class.java)
        return PendingIntent.getBroadcast(
            context,
            1,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
