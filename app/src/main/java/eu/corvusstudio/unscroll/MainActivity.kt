package eu.corvusstudio.unscroll

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

data class AppEntry(val pkg: String, val label: String)

class MainActivity : ComponentActivity() {

    // Bumped on every resume so the screen re-checks settings after you come back.
    private val refresh = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.ensureDefaults(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Screen(refresh.intValue)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh.intValue++
    }
}

// ---------- helpers ----------

fun Context.serviceEnabled(): Boolean {
    val me = ComponentName(this, WatchService::class.java).flattenToString()
    val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
    return list.split(':').any { it.equals(me, ignoreCase = true) }
}

fun Context.batteryUnrestricted(): Boolean =
    getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

fun Context.open(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

fun Context.appDetails() =
    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

fun Context.xiaomiAutostart() = open(
    Intent().setComponent(
        ComponentName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity"
        )
    )
)

fun Context.loadApps(): List<AppEntry> {
    val pm = packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .filter { it.pkg != packageName }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

fun Context.showPauseNotification(until: Long) {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
        NotificationChannel("pause", "Pause", NotificationManager.IMPORTANCE_LOW)
    )
    val n = Notification.Builder(this, "pause")
        .setSmallIcon(R.drawable.ic_launcher)
        .setContentTitle("Unscroll paused")
        .setContentText("Timer turns back on by itself")
        .setUsesChronometer(true)
        .setChronometerCountDown(true)
        .setWhen(until)
        .setShowWhen(true)
        .setOngoing(true)
        .setTimeoutAfter(until - System.currentTimeMillis())
        .build()
    nm.notify(1, n)
}

fun Context.clearPauseNotification() =
    getSystemService(NotificationManager::class.java).cancel(1)

// ---------- UI ----------

@Composable
fun Screen(refresh: Int) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val enabled = remember(refresh) { ctx.serviceEnabled() }
    val battery = remember(refresh) { ctx.batteryUnrestricted() }

    var watched by remember(refresh) { mutableStateOf(Prefs.watched(ctx)) }
    var pauseUntil by remember(refresh) { mutableLongStateOf(Prefs.pauseUntil(ctx)) }
    var query by remember { mutableStateOf("") }
    val apps by produceState(initialValue = emptyList<AppEntry>()) {
        value = withContext(Dispatchers.IO) { ctx.loadApps() }
    }

    // Tick once a second so the pause countdown updates.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(1000) }
    }
    val paused = pauseUntil > now

    val shown = apps
        .filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
        .sortedByDescending { it.pkg in watched }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Spacer(Modifier.height(24.dp))
            Text("Unscroll", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("Closes an app after your session time. Open it again whenever you want.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // --- setup ---
        if (!enabled || !battery) {
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Setup", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        if (!enabled) {
                            Text("1. Turn on Unscroll in Accessibility (under Downloaded apps).")
                            Button(onClick = { ctx.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                                Text("Open Accessibility")
                            }
                            Text(
                                "Switch greyed out? Open App info → ⋮ (top right) → Allow restricted settings, then try again.",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(onClick = { ctx.appDetails() }) { Text("Open App info") }
                        }
                        if (!battery) {
                            Text("2. Let it run in the background, or Xiaomi will kill it.")
                            Button(onClick = {
                                ctx.open(
                                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${ctx.packageName}"))
                                )
                            }) { Text("Battery: no restrictions") }
                        }
                        Text("3. Xiaomi only: turn on Autostart for Unscroll.")
                        OutlinedButton(onClick = { ctx.xiaomiAutostart() }) { Text("Open Autostart") }
                    }
                }
            }
        } else {
            item {
                Text("● Running", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
        }

        // --- pause ---
        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (paused) {
                        val left = (pauseUntil - now) / 1000
                        Text("Paused", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Back on at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pauseUntil))} " +
                                "(%d:%02d left)".format(left / 60, left % 60))
                        Button(onClick = {
                            Prefs.resume(ctx); pauseUntil = 0L; ctx.clearPauseNotification()
                        }) { Text("Turn back on now") }
                    } else {
                        Text("Pause (e.g. video call)", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(15, 30, 60).forEach { m ->
                                OutlinedButton(onClick = {
                                    val until = Prefs.pauseFor(ctx, m)
                                    pauseUntil = until
                                    ctx.showPauseNotification(until)
                                }) { Text("$m min") }
                            }
                        }
                    }
                }
            }
        }

        // --- apps ---
        item {
            Text("Apps", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Search apps") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        items(shown, key = { it.pkg }) { app ->
            val on = app.pkg in watched
            var minutes by remember(app.pkg) { mutableIntStateOf(Prefs.minutes(ctx, app.pkg)) }
            Row(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (on) 0.6f else 0.2f),
                        MaterialTheme.shapes.medium)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(app.label, Modifier.weight(1f))
                if (on) {
                    TextButton(onClick = {
                        minutes = (minutes - 1).coerceAtLeast(1); Prefs.setMinutes(ctx, app.pkg, minutes)
                    }) { Text("−", fontSize = 20.sp) }
                    Text("$minutes min")
                    TextButton(onClick = {
                        minutes = (minutes + 1).coerceAtMost(120); Prefs.setMinutes(ctx, app.pkg, minutes)
                    }) { Text("+", fontSize = 20.sp) }
                }
                Switch(checked = on, onCheckedChange = {
                    Prefs.setWatched(ctx, app.pkg, it); watched = Prefs.watched(ctx)
                })
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}
