package com.asmhanif.bachelorbill

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.asmhanif.bachelorbill.ui.AppRoot
import com.asmhanif.bachelorbill.ui.theme.BachelorBillTheme

class MainActivity : ComponentActivity() {
    private val link = mutableStateOf<String?>(null)
    private val app get() = application as BillApp

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        link.value = intent?.dataString
        setContent {
            BachelorBillTheme {
                AppRoot(app = app, link = link.value, onLinkHandled = { link.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        link.value = intent.dataString
    }

    override fun onStart() {
        super.onStart()
        app.startSync()
    }

    override fun onStop() {
        super.onStop()
        // With "keep syncing in background" off, sync only runs while the app is on screen.
        if (!app.repo.meta.value.background) app.sync.stop()
    }
}
