package it.vdrive.app.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import it.vdrive.app.AppStore
import it.vdrive.app.diagnostics.DiagnosticSession
import it.vdrive.app.ui.theme.VDriveColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lavoro sul vLinker in background, condiviso da Diagnosi ed Esplora dati: ferma la registrazione,
 * apre la sessione e tiene avanzamento, interruzione ed errore per l'interfaccia.
 */
class AdapterRunner(private val context: Context, private val scope: CoroutineScope) {
    val cancel = AtomicBoolean(false)
    var busy by mutableStateOf<String?>(null)
    var fraction by mutableStateOf<Float?>(null)
    var error by mutableStateOf<String?>(null)

    fun run(start: String, work: (DiagnosticSession) -> Unit) {
        cancel.set(false)
        error = null
        busy = start
        fraction = null
        scope.launch(Dispatchers.IO) {
            try {
                DiagnosticSession.openStoppingRecorder(context).use(work)
            } catch (failure: Exception) {
                error = adapterErrorText(failure)
                AppStore.log(context, "Diagnosi non riuscita: ${failure.javaClass.simpleName}")
            } finally {
                busy = null
                fraction = null
            }
        }
    }
}

fun adapterErrorText(error: Exception): String = when (error) {
    is DiagnosticSession.LowBatteryException ->
        "Batteria a %.1f V: mi fermo per non scaricarla. Accendi il motore o riprendi più tardi.".format(error.voltage)
    is DiagnosticSession.CancelledException -> "Interrotta"
    is IllegalStateException, is IOException -> error.message ?: "Errore di collegamento"
    else -> "Errore inatteso: ${error.javaClass.simpleName}"
}

@Composable
fun rememberAdapterRunner(): AdapterRunner {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember { AdapterRunner(context, scope) }
}

/**
 * Scelta di includere il CAN lento (airbag e altre centraline di carrozzeria). Sperimentale:
 * a differenza della prova di ascolto, qui l'app trasmette richieste diagnostiche su quel bus.
 */
@Composable
fun BodyCanSwitch() {
    val context = LocalContext.current
    var checked by remember { mutableStateOf(AppStore.includeBodyCan(context)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Includi il CAN lento (sperimentale)", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Airbag e altre centraline di carrozzeria, pin 1 e 9. L'app vi invia richieste diagnostiche.",
                style = MaterialTheme.typography.bodySmall,
                color = VDriveColors.TextSecondary,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                checked = it
                AppStore.setIncludeBodyCan(context, it)
            },
        )
    }
}

/** Testo, barra e pulsante Interrompi mentre il lavoro è in corso; niente quando è fermo. */
@Composable
fun AdapterProgress(runner: AdapterRunner) {
    val running = runner.busy ?: return
    Text(running, style = MaterialTheme.typography.bodyMedium)
    val value = runner.fraction
    if (value != null) {
        LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth(), color = VDriveColors.Red)
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = VDriveColors.Red)
    }
    OutlinedButton(onClick = { runner.cancel.set(true) }, modifier = Modifier.fillMaxWidth()) { Text("Interrompi") }
}
