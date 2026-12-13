package es.reservanautica.sirius

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Arranca la grabación al encender la tablet o al actualizar la app. */
class ArranqueReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching { RegistroService.ordenar(context) }
        }
    }
}
