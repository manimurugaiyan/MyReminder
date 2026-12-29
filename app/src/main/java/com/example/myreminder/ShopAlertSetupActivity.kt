package com.example.myreminder

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.content.Intent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

class ShopAlertSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Setup(::finish) } }
    }
}

@Composable
private fun Setup(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember {
        mutableStateOf("Get an alert near any branch of a shop with open items. Your location is sent to OpenStreetMap to find branches.")
    }
    fun check() {
        if (!ShoppingGeo.hasPermission(context)) {
            ShoppingGeo.setEnabled(context, false)
            status = "Alerts stay off until location is set to Allow all the time."
            return
        }
        ShoppingGeo.setEnabled(context, true)
        status = "Looking for branches…"
        scope.launch { status = ShoppingGeo.sync(context.applicationContext, true) }
    }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { check() }
    val foreground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        when {
            granted[Manifest.permission.ACCESS_FINE_LOCATION] != true -> {
                ShoppingGeo.setEnabled(context, false)
                status = "Precise location was not allowed."
            }
            Build.VERSION.SDK_INT >= 29 && !ShoppingGeo.hasPermission(context) -> {
                status = "Choose Allow all the time."
                background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
            else -> check()
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Shop nearby alerts") },
        text = { Text(status) },
        confirmButton = {
            TextButton(onClick = {
                val wanted = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
                foreground.launch(wanted.toTypedArray())
            }) { Text("Turn on / check now") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

/** The on/off row on the Settings & sound screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShopAlertSettingCard() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var on by remember { mutableStateOf(ShoppingGeo.isEnabled(context)) }
    // The setup popup can switch it back off, so re-read on return.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) on = ShoppingGeo.isEnabled(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var gap by remember { mutableStateOf(ShoppingGeo.gapHours(context)) }
    var limit by remember { mutableStateOf(ShoppingGeo.maxShops(context)) }
    Card(Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Shop nearby alerts")
                Text("Uses your location to alert you near a listed shop", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = on, onCheckedChange = { wanted ->
                on = wanted
                ShoppingGeo.setEnabled(context, wanted)
                if (wanted) context.startActivity(Intent(context, ShopAlertSetupActivity::class.java))
            })
        }
        if (on) {
            Text("Time between alerts for the same shop", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 8, 24).forEach { h ->
                    FilterChip(gap == h, { gap = h; ShoppingGeo.setGapHours(context, h) }, label = { Text("$h h") })
                }
            }
            Text("Most shops to look up (recently edited first)", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(3, 5, 8, 10).forEach { n ->
                    FilterChip(limit == n, { limit = n; ShoppingGeo.setMaxShops(context, n) }, label = { Text("$n") })
                }
            }
        }
      }
    }
}
