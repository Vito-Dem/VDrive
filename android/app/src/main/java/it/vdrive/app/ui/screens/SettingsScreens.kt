package it.vdrive.app.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.vdrive.app.AppStore
import it.vdrive.app.data.DataExport
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.data.ZoneEntity
import it.vdrive.app.recording.LiveState
import it.vdrive.app.recording.RecorderState
import it.vdrive.app.recording.RecordingService
import it.vdrive.app.sync.ApiClient
import it.vdrive.app.sync.Login
import it.vdrive.app.sync.LoginException
import it.vdrive.app.sync.RestoreScheduler
import it.vdrive.app.sync.RestoreState
import it.vdrive.app.sync.SyncScheduler
import it.vdrive.app.sync.SyncState
import it.vdrive.app.sync.TokenVault
import it.vdrive.app.ui.EmptyMessage
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.formatDay
import it.vdrive.app.ui.formatTime
import it.vdrive.app.ui.theme.VDriveColors
import it.vdrive.app.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

private const val PRIVATE_ZONE_RADIUS_M = 300.0
private const val MAX_LOG_LINES = 200

/** Accesso riuscito con un utente diverso da quello dei dati sul telefono, in attesa di conferma. */
private class OtherUserLogin(val login: Login, val previousUser: String, val unsyncedTrips: Int)

private fun Context.granted(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun PrimaryAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = VDriveColors.Red),
    ) {
        Text(label)
    }
}

@Composable
fun MoreScreen(onNavigate: (String) -> Unit) {
    ScreenColumn("Altro") {
        MoreRow("Diagnosi", "Errori della centralina", Icons.Outlined.Build) { onNavigate("diagnostics") }
        MoreRow("Rifornimenti", "Pieni, litri, prezzi e spesa", Icons.Outlined.LocalGasStation) { onNavigate("fuel") }
        MoreRow("Impostazioni", "Dispositivi, server e privacy", Icons.Outlined.Settings) { onNavigate("settings") }
    }
}

@Composable
private fun MoreRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    VCard(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = VDriveColors.RedText)
            Column(Modifier.weight(1f)) {
                CardTitle(title)
                SecondaryText(subtitle)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@SuppressLint("MissingPermission")
private fun bondedDevices(context: Context): List<BluetoothDevice> =
    context.getSystemService(BluetoothManager::class.java).adapter
        ?.bondedDevices.orEmpty().sortedBy { it.name.orEmpty() }

@SuppressLint("MissingPermission")
private fun deviceName(device: BluetoothDevice) = device.name ?: device.address

@Composable
private fun DevicePicker(
    title: String,
    devices: List<BluetoothDevice>,
    onDismiss: () -> Unit,
    onPick: (BluetoothDevice) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                devices.forEach { device ->
                    TextButton(onClick = { onPick(device) }, modifier = Modifier.fillMaxWidth()) {
                        Text(deviceName(device))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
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

@Composable
fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
    }
    val associationResult = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        refresh++
    }

    fun associate(device: BluetoothDevice) {
        val manager = context.getSystemService(CompanionDeviceManager::class.java)
        manager.myAssociations.forEach { manager.disassociate(it.id) }
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(device.address).build())
            .setSingleDevice(true)
            .build()
        manager.associate(request, context.mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                associationResult.launch(IntentSenderRequest.Builder(intentSender).build())
            }

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                observePresence(manager, associationInfo)
                AppStore.saveCarName(context, deviceName(device))
                refresh++
            }

            override fun onFailure(error: CharSequence?) {
                message = "Associazione non riuscita. Riprova vicino all'auto."
            }
        })
    }

    @Suppress("UNUSED_EXPRESSION") refresh
    val baseGranted = context.granted(Manifest.permission.BLUETOOTH_CONNECT) &&
        context.granted(Manifest.permission.ACCESS_FINE_LOCATION)
    val alwaysGranted = context.granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    val carName = AppStore.carName(context)
    val adapterName = AppStore.adapterName(context)

    ScreenColumn("Configurazione") {
        SecondaryText("Prima abbina Uconnect e vLinker nelle impostazioni Bluetooth del telefono.")
        VCard {
            CardTitle("1. Bluetooth, posizione e notifiche")
            SecondaryText("Servono per collegarsi all'auto, registrare il percorso e mostrare lo stato.")
            PrimaryAction(if (baseGranted) "Concessi" else "Concedi", enabled = !baseGranted) {
                permissions.launch(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ),
                )
            }
        }
        VCard {
            CardTitle("2. Posizione sempre attiva")
            SecondaryText("Permette di registrare il GPS quando l'app parte da sola. Scegli Consenti sempre.")
            PrimaryAction(if (alwaysGranted) "Concessa" else "Apri permesso", enabled = baseGranted && !alwaysGranted) {
                permissions.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }
        }
        VCard {
            CardTitle("3. Uconnect")
            SecondaryText(carName ?: "Quando si collega, VDrive avvia il registratore.")
            PrimaryAction("Scegli Uconnect", enabled = baseGranted) { picker = "car" }
        }
        VCard {
            CardTitle("4. vLinker")
            SecondaryText(adapterName ?: "È l'adattatore inserito nella presa OBD.")
            PrimaryAction("Scegli vLinker", enabled = baseGranted) { picker = "adapter" }
        }
        message?.let { Text(it, color = VDriveColors.RedText) }
        OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(if (carName != null && adapterName != null) "Fine" else "Continua più tardi")
        }
    }

    picker?.let { target ->
        val devices = bondedDevices(context)
        DevicePicker(
            title = if (target == "car") "Scegli Uconnect" else "Scegli vLinker",
            devices = devices,
            onDismiss = { picker = null },
            onPick = { device ->
                picker = null
                if (target == "car") {
                    associate(device)
                } else {
                    AppStore.saveAdapter(context, device.address, deviceName(device))
                    refresh++
                }
            },
        )
    }
}

@Composable
fun ConnectionTestScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var log by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        while (true) {
            log = withContext(Dispatchers.IO) {
                AppStore.readLog(context).lines().takeLast(MAX_LOG_LINES).joinToString("\n")
            }
            delay(1_000)
        }
    }
    ScreenColumn("Prova connessione", onBack = onBack) {
        SecondaryText("Con il motore acceso, avvia la prova e controlla qui cosa risponde l'auto.")
        PrimaryAction("Prova subito", enabled = AppStore.adapterAddress(context) != null) {
            AppStore.log(context, "Prova manuale avviata")
            context.startForegroundService(
                Intent(context, RecordingService::class.java).putExtra(RecordingService.EXTRA_MANUAL, true),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = RecordingService::requestStop, modifier = Modifier.weight(1f)) { Text("Ferma") }
            OutlinedButton(
                onClick = {
                    AppStore.clearLog(context)
                    version++
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("Cancella")
            }
        }
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, AppStore.readLog(context).takeLast(90_000))
                context.startActivity(Intent.createChooser(send, "Condividi log"))
            },
        ) {
            Text("Condividi log")
        }
        VCard {
            Text(log.ifBlank { "Nessun evento" }, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
    }
}

@SuppressLint("MissingPermission")
private fun lastLocation(context: Context): Location? {
    val manager = context.getSystemService(LocationManager::class.java)
    return listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .filter(manager::isProviderEnabled)
        .mapNotNull(manager::getLastKnownLocation)
        .maxByOrNull { it.time }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigate: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val vault = remember { TokenVault(context) }
    val database = remember { VDriveDatabase.get(context) }
    val zones by remember { database.records().observeZones() }.collectAsStateWithLifecycle(emptyList())
    var connected by remember { mutableStateOf(vault.isConnected && !vault.expired) }
    var serverUrl by remember { mutableStateOf(vault.serverUrl.orEmpty()) }
    var username by remember { mutableStateOf(vault.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var otherUser by remember { mutableStateOf<OtherUserLogin?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val restoreStatus by RestoreState.message.collectAsStateWithLifecycle()
    val updateStatus by AppUpdater.status.collectAsStateWithLifecycle()
    val syncStatus by SyncState.message.collectAsStateWithLifecycle()

    fun work(action: () -> String) {
        busy = true
        scope.launch {
            message = withContext(Dispatchers.IO) {
                try {
                    action()
                } catch (error: LoginException) {
                    error.message ?: "Accesso non riuscito"
                } catch (error: IOException) {
                    "Server non raggiungibile o richiesta rifiutata"
                } catch (error: IllegalArgumentException) {
                    error.message ?: "Dati non validi"
                }
            }
            connected = vault.isConnected && !vault.expired
            busy = false
        }
    }

    fun finishLogin(login: Login): String {
        ApiClient(context).accept(login)
        password = ""
        SyncScheduler.syncNow(context)
        // Telefono nuovo o app reinstallata: i viaggi sul server tornano nell'app.
        if (database.trips().count() > 0) return "Accesso riuscito"
        RestoreScheduler.restore(context)
        return "Accesso riuscito: ripristino i dati dal server"
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            work {
                DataExport.write(context, uri)
                "Esportazione completata"
            }
        }
    }

    ScreenColumn("Impostazioni", onBack = onBack) {
        VCard {
            CardTitle("Dispositivi")
            SecondaryText("Uconnect: ${AppStore.carName(context) ?: "non scelto"}")
            SecondaryText("vLinker: ${AppStore.adapterName(context) ?: "non scelto"}")
            OutlinedButton(onClick = { onNavigate("setup") }, modifier = Modifier.fillMaxWidth()) {
                Text("Apri configurazione")
            }
            OutlinedButton(onClick = { onNavigate("connection-test") }, modifier = Modifier.fillMaxWidth()) {
                Text("Prova connessione")
            }
        }
        VCard {
            CardTitle("Server")
            if (connected) {
                SecondaryText(vault.serverUrl.orEmpty())
                vault.username?.let { SecondaryText("Utente: $it") }
                val last = AppStore.lastSync(context)
                SecondaryText(last?.let { "Ultima sincronizzazione: ${formatDay(it)} ${formatTime(it)}" } ?: "Non ancora sincronizzato")
                // Durante un invio l'errore salvato è quello del tentativo precedente: non va mostrato.
                val syncing = syncStatus
                if (syncing != null) {
                    SecondaryText(syncing)
                } else {
                    AppStore.syncError(context)?.let { Text(it, color = VDriveColors.Warning) }
                }
                PrimaryAction("Sincronizza ora", enabled = !busy) {
                    SyncScheduler.syncNow(context)
                    message = "Sincronizzazione richiesta"
                }
                OutlinedButton(
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { RestoreScheduler.restore(context) },
                ) {
                    Text("Ripristina i dati dal server")
                }
                restoreStatus?.let { SecondaryText(it) }
                OutlinedButton(
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        work {
                            ApiClient(context).logout()
                            "Sei uscito: i viaggi restano sul telefono"
                        }
                    },
                ) {
                    Text("Esci")
                }
            } else {
                SecondaryText(
                    if (vault.expired) {
                        "La sessione non è più valida: accedi di nuovo. I viaggi sul telefono non si perdono."
                    } else {
                        "Usa lo stesso account del sito. Lo crea l'amministratore del server."
                    },
                )
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Indirizzo https") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Email") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Email,
                    ),
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                )
                val complete = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotEmpty()
                PrimaryAction("Accedi", enabled = !busy && complete) {
                    work {
                        val login = ApiClient(context).login(serverUrl, username, password)
                        if (vault.ownerId == null || vault.ownerId == login.userId) {
                            finishLogin(login)
                        } else {
                            // I dati sul telefono sono di un altro utente: non devono finire sul nuovo account.
                            otherUser = OtherUserLogin(login, vault.username.orEmpty(), database.trips().unsyncedCount())
                            "Conferma il cambio di utente"
                        }
                    }
                }
                TextButton(
                    enabled = serverUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        message = try {
                            uriHandler.openUri(ApiClient.forgotPasswordUrl(serverUrl))
                            null
                        } catch (error: IllegalArgumentException) {
                            error.message ?: "Indirizzo non valido"
                        }
                    },
                ) {
                    Text("Password dimenticata?")
                }
            }
        }
        VCard {
            CardTitle("Zone private")
            SecondaryText("Entro 300 metri da queste zone le coordinate GPS non vengono salvate.")
            zones.forEach { zone ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(zone.name, modifier = Modifier.weight(1f))
                    IconButton(onClick = { scope.launch(Dispatchers.IO) { database.records().deleteZone(zone.id) } }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Elimina zona")
                    }
                }
            }
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val location = if (context.granted(Manifest.permission.ACCESS_FINE_LOCATION)) lastLocation(context) else null
                    if (location == null) {
                        message = "Posizione non disponibile"
                    } else {
                        val zone = ZoneEntity(
                            id = UUID.randomUUID().toString(),
                            name = "Zona ${zones.size + 1}",
                            lat = location.latitude,
                            lon = location.longitude,
                            radiusM = PRIVATE_ZONE_RADIUS_M,
                        )
                        scope.launch(Dispatchers.IO) { database.records().saveZone(zone) }
                    }
                },
            ) {
                Text("Aggiungi la posizione attuale")
            }
        }
        VCard {
            CardTitle("I tuoi dati")
            OutlinedButton(onClick = { exporter.launch("vdrive-dati.json") }, modifier = Modifier.fillMaxWidth()) {
                Text("Esporta dal telefono")
            }
            OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Cancella tutti i dati", color = VDriveColors.RedText)
            }
        }
        VCard {
            CardTitle("Aggiornamento app")
            SecondaryText("Versione ${AppUpdater.installedName(context)}")
            PrimaryAction("Cerca e installa aggiornamenti", enabled = !updateStatus.busy) { AppUpdater.update(context) }
            updateStatus.message?.let { SecondaryText(it) }
        }
        message?.let { EmptyMessage("Stato", it) }
    }

    otherUser?.let { pending ->
        fun cancel() {
            otherUser = null
            work {
                ApiClient(context).discard(pending.login)
                "Accesso annullato: i dati sul telefono non sono cambiati"
            }
        }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text("Cambiare utente?") },
            text = {
                val lost = when (pending.unsyncedTrips) {
                    0 -> "I suoi viaggi sono già sul server."
                    1 -> "Un viaggio non è ancora sul server e andrà perso."
                    else -> "${pending.unsyncedTrips} viaggi non sono ancora sul server e andranno persi."
                }
                Text(
                    "Sul telefono ci sono i dati di ${pending.previousUser}. Per entrare come " +
                        "${pending.login.username} vengono cancellati dal telefono, zone private comprese. $lost",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        otherUser = null
                        work {
                            if (LiveState.data.value.state != RecorderState.Idle) {
                                ApiClient(context).discard(pending.login)
                                "Termina il viaggio in corso prima di cambiare utente"
                            } else {
                                database.clearAllTables()
                                finishLogin(pending.login)
                            }
                        }
                    },
                ) {
                    Text("Cancella e accedi", color = VDriveColors.RedText)
                }
            },
            dismissButton = { TextButton(onClick = ::cancel) { Text("Annulla") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Cancellare tutti i dati?") },
            text = { Text("Viaggi, percorsi, errori e rifornimenti verranno eliminati dal telefono e dal server.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        work {
                            if (vault.isConnected) ApiClient(context).deleteServerData()
                            database.trips().deleteAll()
                            database.records().deleteDriveData()
                            "Dati cancellati"
                        }
                    },
                ) {
                    Text("Cancella", color = VDriveColors.RedText)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annulla") } },
        )
    }
}
