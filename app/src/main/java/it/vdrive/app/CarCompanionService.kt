package it.vdrive.app

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.content.Intent

/** Android la avvia solo quando il dispositivo associato (Uconnect) si connette o si disconnette. */
class CarCompanionService : CompanionDeviceService() {

    @Deprecated("Usato fino ad Android 15")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        carConnected()
    }

    @Deprecated("Usato fino ad Android 15")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        carDisconnected()
    }

    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        when (event.event) {
            DevicePresenceEvent.EVENT_BT_CONNECTED -> carConnected()
            DevicePresenceEvent.EVENT_BT_DISCONNECTED -> carDisconnected()
        }
    }

    private fun carConnected() {
        ProbeStore.log(this, "Uconnect connesso: avvio il controllo del vLinker")
        try {
            startForegroundService(Intent(this, ProbeService::class.java))
        } catch (error: RuntimeException) {
            ProbeStore.log(this, "ERRORE avvio in background: ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    private fun carDisconnected() {
        ProbeStore.log(this, "Uconnect disconnesso")
        ProbeService.requestStop()
    }
}
