package com.autoposter

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoposter.data.AppSettings
import com.autoposter.data.PosterDao
import com.autoposter.data.PostLog
import com.autoposter.data.QueueItem
import com.autoposter.data.TokenStore
import com.autoposter.scheduler.PosterScheduler
import com.autoposter.scheduler.PublishWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = (application as PosterApplication).database.dao()
        setContent { PosterApp(dao, TokenStore(this)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PosterApp(dao: PosterDao, tokenStore: TokenStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val queue by dao.observeQueue().collectAsStateWithLifecycle(initialValue = emptyList())
    val logs by dao.observeLogs().collectAsStateWithLifecycle(initialValue = emptyList())
    val savedSettings by dao.observeSettings().collectAsStateWithLifecycle(initialValue = null)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by remember { mutableStateOf(AppSettings()) }
    var token by remember { mutableStateOf(tokenStore.getToken()) }
    var verifyText by remember { mutableStateOf("") }
    var verifying by remember { mutableStateOf(false) }
    var snackbar by remember { mutableStateOf("") }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(savedSettings) { if (savedSettings != null) settings = savedSettings!! }
    LaunchedEffect(Unit) { if (savedSettings == null) dao.saveSettings(AppSettings()) }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbar) { if (snackbar.isNotBlank()) { snackbarHostState.showSnackbar(snackbar); snackbar = "" } }

    MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF315CBA), secondary = androidx.compose.ui.graphics.Color(0xFF536B96))) {
        Scaffold(
            topBar = { TopAppBar(title = { Column { Text("Page Auto Poster", fontWeight = FontWeight.Bold); Text("Daily videos & Reels", style = MaterialTheme.typography.labelMedium) } }) },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.PlayArrow, null) }, label = { Text("Queue") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Text("⚙") }, label = { Text("Schedule & FB") })
                    NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Text("☷") }, label = { Text("Logs") })
                }
            }
        ) { padding ->
            when (tab) {
                0 -> QueueScreen(Modifier.padding(padding), dao, queue, logs, settings.defaultPostType,
                    onMessage = { snackbar = it })
                1 -> SettingsScreen(Modifier.padding(padding), settings, token, verifyText, verifying,
                    onSettings = { settings = it }, onToken = { token = it },
                    onSave = {
                        scope.launch {
                            dao.saveSettings(settings)
                            tokenStore.saveToken(token)
                            withContext(Dispatchers.IO) { PosterScheduler.update(context, settings.autoSchedule) }
                            snackbar = "Settings saved"
                        }
                    }, onVerify = {
                        scope.launch {
                            verifying = true
                            verifyText = "Verifying…"
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    require(settings.pageId.isNotBlank()) { "Enter a Page ID first." }
                                    require(token.isNotBlank()) { "Enter a Page Access Token first." }
                                    com.autoposter.graph.GraphApi(context.contentResolver).verifyPage(settings.pageId, token)
                                }
                            }
                            verifyText = result.getOrElse { it.message ?: "Verification failed" }
                            verifying = false
                        }
                    }, onBattery = {
                        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                            .onFailure { snackbar = "Open Android Settings > Apps > Page Auto Poster > Battery" }
                    })
                else -> LogsScreen(Modifier.padding(padding), logs)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueScreen(modifier: Modifier, dao: PosterDao, queue: List<QueueItem>, logs: List<PostLog>, defaultType: String, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) { }
            val name = try {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val index = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (c.moveToFirst() && index >= 0) c.getString(index) else null
                }
            } catch (_: Exception) { null } ?: "Video ${System.currentTimeMillis()}"
            scope.launch {
                dao.insertItem(QueueItem(uri = uri.toString(), displayName = name, postType = defaultType, title = name.substringBeforeLast('.', name), description = ""))
                onMessage("Added $name")
            }
        }
    }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column { Text("Posting queue", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("${queue.size} video${if (queue.size == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall) }
            Button(onClick = { picker.launch(arrayOf("video/mp4", "video/quicktime", "video/*")) }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add video") }
        }
        if (queue.isEmpty()) {
            Card(Modifier.fillMaxWidth().padding(top = 12.dp)) { Column(Modifier.padding(20.dp)) { Text("Your queue is empty", fontWeight = FontWeight.SemiBold); Text("Choose an MP4 or MOV video to add it. Use Post Now to publish immediately, or turn on the daily scheduler in Settings.", modifier = Modifier.padding(top = 6.dp)) } }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            items(queue, key = { it.id }) { item ->
                val failed = logs.any { it.queueItemId == item.id && it.status == "FAILED" }
                QueueCard(item, failed, onUpdate = { updated -> scope.launch { dao.updateItem(updated) } },
                    onPost = { PosterScheduler.enqueueNow(context, item.id); onMessage("${item.displayName} queued for publishing") },
                    onDelete = { scope.launch { dao.deleteItem(item.id); onMessage("Removed from queue") } },
                    onMove = { delta -> scope.launch {
                        val index = queue.indexOfFirst { it.id == item.id }
                        val other = index + delta
                        if (other in queue.indices) {
                            val reordered = queue.toMutableList()
                            val moving = reordered.removeAt(index)
                            reordered.add(other, moving)
                            reordered.forEachIndexed { newIndex, queued -> dao.updateItem(queued.copy(position = newIndex)) }
                        }
                    } })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueCard(item: QueueItem, failed: Boolean, onUpdate: (QueueItem) -> Unit, onPost: () -> Unit, onDelete: () -> Unit, onMove: (Int) -> Unit) {
    var expanded by remember(item.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(item.displayName, fontWeight = FontWeight.SemiBold, maxLines = 2); Text(item.postType, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                IconButton(onClick = { onMove(-1) }) { Icon(Icons.Default.ArrowUpward, "Move up") }
                IconButton(onClick = { onMove(1) }) { Icon(Icons.Default.ArrowDownward, "Move down") }
            }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                OutlinedTextField(value = item.postType, onValueChange = {}, readOnly = true, label = { Text("Post type") }, modifier = Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    listOf("Reel", "Standard Video").forEach { type -> DropdownMenuItem(text = { Text(type) }, onClick = { onUpdate(item.copy(postType = type)); expanded = false }) }
                }
            }
            if (item.postType == "Standard Video") {
                OutlinedTextField(item.title, { onUpdate(item.copy(title = it)) }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true)
            }
            OutlinedTextField(item.description, { onUpdate(item.copy(description = it)) }, label = { Text("Caption / description / hashtags") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2, maxLines = 5)
            if (failed) Text("Last attempt failed — review Logs, then retry.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onPost, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PlayArrow, null); Text(if (failed) "Retry failed" else "Post Now") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Delete from queue", tint = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(modifier: Modifier, settings: AppSettings, token: String, verifyText: String, verifying: Boolean,
                           onSettings: (AppSettings) -> Unit, onToken: (String) -> Unit, onSave: () -> Unit, onVerify: () -> Unit, onBattery: () -> Unit) {
    val context = LocalContext.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Schedule & Facebook", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Facebook Page credentials", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(settings.pageId, { onSettings(settings.copy(pageId = it)) }, label = { Text("Facebook Page ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(token, onToken, label = { Text("Page Access Token") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
            Text("Token is stored on this device using Android encrypted preferences. Never share it.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onVerify, enabled = !verifying) { Text(if (verifying) "Checking…" else "Verify FB Page") }
                if (verifyText.isNotBlank()) Text(verifyText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }
        } }
        Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Daily scheduler", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Auto-schedule daily post"); Text("Uses the first item in your queue", style = MaterialTheme.typography.bodySmall) }; Switch(settings.autoSchedule, { onSettings(settings.copy(autoSchedule = it)) }) }
            OutlinedButton(onClick = {
                val p = settings.dailyTime.split(":")
                TimePickerDialog(context, { _, h, m -> onSettings(settings.copy(dailyTime = "%02d:%02d".format(h, m))) }, p.getOrNull(0)?.toIntOrNull() ?: 9, p.getOrNull(1)?.toIntOrNull() ?: 0, false).show()
            }) { Text("Daily post time · ${settings.dailyTime}") }
            Text("WorkManager runs near the selected time when Android permits; network availability and battery policies may delay it.", style = MaterialTheme.typography.bodySmall)
            var typeExpanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = typeExpanded, onExpandedChange = { typeExpanded = !typeExpanded }) {
                OutlinedTextField(settings.defaultPostType, {}, readOnly = true, label = { Text("Default post type for new videos") }, modifier = Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(typeExpanded, { typeExpanded = false }) {
                    listOf("Reel", "Standard Video").forEach { ExposedDropdownMenuItem(text = { Text(it) }, onClick = { onSettings(settings.copy(defaultPostType = it)); typeExpanded = false }) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Dry Run"); Text("Simulate queue processing; do not contact Facebook", style = MaterialTheme.typography.bodySmall) }; Switch(settings.dryRun, { onSettings(settings.copy(dryRun = it)) }) }
            Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) { Text("Save settings & apply schedule") }
        } }
        Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Token setup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("In Meta for Developers, create/select an app, add the Facebook Login and Pages API products, request the required Page permissions (typically pages_show_list, pages_read_engagement, pages_manage_posts), then generate a Page Access Token for the Page. Your app may require App Review / business verification for people outside your roles. Use a long-lived token only where Meta permits it.", style = MaterialTheme.typography.bodySmall)
            Text("A Page token and Page ID are required for live publishing. Dry Run is enabled by default. Check Meta's current platform policies and API version support before production use.", style = MaterialTheme.typography.bodySmall)
        } }
        OutlinedButton(onClick = onBattery, modifier = Modifier.fillMaxWidth()) { Text("Battery optimization settings") }
        Text("For reliability, set this app's battery use to Unrestricted / disable optimization in Android settings. Device manufacturers may still limit background work.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun LogsScreen(modifier: Modifier, logs: List<PostLog>) {
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text("Post history", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (logs.isEmpty()) Text("No attempts recorded yet. Scheduled and manual attempts will appear here.", modifier = Modifier.padding(top = 12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 18.dp)) {
            items(logs, key = { it.id }) { log ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(log.status, fontWeight = FontWeight.Bold, color = when (log.status) { "FAILED" -> MaterialTheme.colorScheme.error; "SUCCESS" -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.tertiary }); Spacer(Modifier.width(8.dp)); Text(log.attemptType, style = MaterialTheme.typography.labelMedium); Spacer(Modifier.weight(1f)); Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(log.createdAt)), style = MaterialTheme.typography.labelSmall) }
                    Text(log.itemName, fontWeight = FontWeight.SemiBold)
                    if (!log.facebookId.isNullOrBlank()) Text("Facebook ID: ${log.facebookId}", style = MaterialTheme.typography.bodySmall)
                    if (log.slotKey != null) Text("Slot: ${log.slotKey}", style = MaterialTheme.typography.bodySmall)
                    if (log.message.isNotBlank()) Text(log.message, style = MaterialTheme.typography.bodySmall)
                } }
            }
        }
    }
}
