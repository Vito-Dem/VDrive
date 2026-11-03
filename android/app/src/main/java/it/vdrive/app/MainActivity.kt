package it.vdrive.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import it.vdrive.app.ui.VDriveApp
import it.vdrive.app.ui.theme.VDriveTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VDriveTheme {
                VDriveApp(
                    onOpenConnectionTest = {
                        startActivity(Intent(this, ProbeActivity::class.java))
                    },
                )
            }
        }
    }
}
