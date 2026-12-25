package dev.hyperears.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dev.hyperears.bridge.BroadcastIdentity
import dev.hyperears.bridge.ModuleContract
import dev.hyperears.integration.StandardControlRequest

/** Home screen battery widget displaying Left, Right, and Charging Case levels. */
class EarbudBatteryWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        requestStateSnapshot(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val views = EarbudBatteryWidgetRenderer.render(context, EarbudBatteryWidgetStore.readPrimary(context))
        appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
        requestStateSnapshot(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val views = EarbudBatteryWidgetRenderer.render(context, EarbudBatteryWidgetStore.readPrimary(context))
        appWidgetManager.updateAppWidget(appWidgetId, views)
    }

    override fun onDisabled(context: Context) {
        EarbudBatteryWidgetStore.clear(context)
        super.onDisabled(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_REFRESH) {
            requestStateSnapshot(context)
            requestLiveRefresh(context)
        }
    }

    private fun requestStateSnapshot(context: Context) {
        runCatching {
            BroadcastIdentity.send(
                context,
                ModuleContract.requestState(ModuleContract.MODULE_PACKAGE)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
        }
    }

    private fun requestLiveRefresh(context: Context) {
        val primary = EarbudBatteryWidgetStore.readPrimary(context)
        val address = primary.address?.takeIf(String::isNotBlank) ?: return
        val token = primary.sessionToken.takeIf(String::isNotBlank) ?: return
        if (!primary.connected) return
        runCatching {
            BroadcastIdentity.send(
                context,
                ModuleContract.control(StandardControlRequest.Refresh, address, token)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
        }
    }

    internal companion object {
        const val ACTION_WIDGET_REFRESH = "dev.hyperears.action.WIDGET_REFRESH"

        fun hasActiveWidgets(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context) ?: return false
            return manager.getAppWidgetIds(ComponentName(context, EarbudBatteryWidgetProvider::class.java))
                .isNotEmpty()
        }

        fun renderAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, EarbudBatteryWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = EarbudBatteryWidgetRenderer.render(context, EarbudBatteryWidgetStore.readPrimary(context))
            manager.updateAppWidget(ids, views)
        }
    }
}
