package it.vdrive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

@SuppressLint("MissingPermission", "SetTextI18n")
class ProbeActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            renderState()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(PADDING, PADDING, PADDING, PADDING)
        }
        statusView = TextView(this)
        root.addView(statusView)

        addButton(root, "1. Concedi Bluetooth, GPS e notifiche") { requestBasePermissions() }
        addButton(root, "2. Consenti posizione sempre") { requestBackgroundLocation() }
        addButton(root, "3. Scegli Uconnect") { chooseDevice("Scegli l'Uconnect", ::associateCar) }
        addButton(root, "4. Scegli vLinker") { chooseDevice("Scegli il vLinker", ::saveAdapter) }
        addButton(root, "Prova subito") { startManualProbe() }
        addButton(root, "Ferma prova") { ProbeService.requestStop() }
        addButton(root, "Condividi log") { shareLog() }
        addButton(root, "Cancella log") { ProbeStore.clearLog(this); renderState() }

        logView = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 11f
        }
        root.addView(
            ScrollView(this).apply { addView(logView) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun addButton(parent: LinearLayout, label: String, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        })
    }

    private fun granted(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun renderState() {
        val car = ProbeStore.carName(this) ?: "non scelto"
        val adapter = ProbeStore.adapterName(this) ?: "non scelto"
        val always = if (granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) "sì" else "no"
        statusView.text = "Uconnect: $car\nvLinker: $adapter\nPosizione sempre: $always"
        logView.text = ProbeStore.readLog(this).lines().takeLast(MAX_VISIBLE_LINES).joinToString("\n")
    }

    private fun requestBasePermissions() {
        requestPermissions(
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            ),
            REQUEST_PERMISSIONS,
        )
    }

    private fun requestBackgroundLocation() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            toast("Completa prima il passaggio 1")
            return
        }
        requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQUEST_PERMISSIONS)
    }

    private fun chooseDevice(title: String, onChosen: (BluetoothDevice) -> Unit) {
        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            toast("Completa prima il passaggio 1")
            return
        }
        val devices = getSystemService(BluetoothManager::class.java).adapter
            ?.bondedDevices.orEmpty().sortedBy { it.name.orEmpty() }
        if (devices.isEmpty()) {
            toast("Associa prima il dispositivo nelle impostazioni Bluetooth")
            return
        }
        val labels = devices.map { "${it.name}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, index -> onChosen(devices[index]) }
            .show()
    }

    private fun saveAdapter(device: BluetoothDevice) {
        ProbeStore.saveAdapter(this, device.address, device.name.orEmpty())
        ProbeStore.log(this, "vLinker scelto: ${device.name} (${device.address})")
        renderState()
    }

    private fun associateCar(device: BluetoothDevice) {
        val manager = getSystemService(CompanionDeviceManager::class.java)
        manager.myAssociations.forEach { manager.disassociate(it.id) }
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(device.address).build())
            .setSingleDevice(true)
            .build()
        manager.associate(request, mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                startIntentSenderForResult(intentSender, REQUEST_ASSOCIATION, null, 0, 0, 0)
            }

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                observePresence(manager, associationInfo)
                ProbeStore.saveCarName(this@ProbeActivity, device.name.orEmpty())
                ProbeStore.log(this@ProbeActivity, "Uconnect associato: ${device.name} (${device.address})")
                renderState()
            }

            override fun onFailure(error: CharSequence?) {
                ProbeStore.log(this@ProbeActivity, "ERRORE associazione: $error")
                renderState()
            }
        })
    }

    private fun observePresence(manager: CompanionDeviceManager, association: AssociationInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            manager.startObservingDevicePresence(
                ObservingDevicePresenceRequest.Builder().setAssociationId(association.id).build(),
            )
        } else {
            manager.startObservingDevicePresence(association.deviceMacAddress.toString())
        }
    }

    private fun startManualProbe() {
        if (ProbeStore.adapterAddress(this) == null) {
            toast("Scegli prima il vLinker")
            return
        }
        ProbeStore.log(this, "Prova manuale avviata")
        startForegroundService(
            Intent(this, ProbeService::class.java).putExtra(ProbeService.EXTRA_MANUAL, true),
        )
    }

    private fun shareLog() {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Log VDrive")
            .putExtra(Intent.EXTRA_TEXT, ProbeStore.readLog(this).takeLast(MAX_SHARED_CHARS))
        startActivity(Intent.createChooser(send, "Condividi log"))
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 1
        const val REQUEST_ASSOCIATION = 2
        const val REFRESH_MS = 1_000L
        const val PADDING = 32
        const val MAX_VISIBLE_LINES = 200
        const val MAX_SHARED_CHARS = 90_000
    }
}
