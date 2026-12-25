package dev.hyperears.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.hyperears.bridge.BroadcastIdentity
import dev.hyperears.bridge.ModuleContract

/** Receives authenticated Bluetooth session broadcasts and refreshes active battery widgets. */
class EarbudBatteryWidgetStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ModuleContract.ACTION_STATE_CHANGED) return
        if (!BroadcastIdentity.accepts(context, sentFromPackage, sentFromUid, ModuleContract.BLUETOOTH_PACKAGE)) return
        if (!EarbudBatteryWidgetProvider.hasActiveWidgets(context)) return
        val state = with(ModuleContract) { intent.readState() } ?: return
        val token = with(ModuleContract) { intent.readSessionToken() } ?: return
        if (EarbudBatteryWidgetStore.accept(context, state, token)) {
            EarbudBatteryWidgetProvider.renderAll(context)
        }
    }
}
