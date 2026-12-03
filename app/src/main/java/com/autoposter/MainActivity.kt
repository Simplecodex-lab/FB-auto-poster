package com.autoposter

import android.Manifest
import android.app.DatePickerDialog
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoposter.data.AppSettings
import com.autoposter.data.PostLog
import com.autoposter.data.PosterDao
import com.autoposter.data.QueueItem
import com.autoposter.data.SavedPage
import com.autoposter.data.TokenStore
import com.autoposter.graph.GraphApi
import com.autoposter.scheduler.PosterScheduler
import com.autoposter.ui.AppTheme
import com.autoposter.ui.Brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = (application as PosterApplication).database.dao()
        setContent { AppTheme { PosterApp(dao, TokenStore(this)) } }
    }
}

private fun formatTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

/** Suggests the next free slot: the day after this Page's last scheduled video (same time of day), else 9:00 AM. */
private fun suggestTime(lastForPage: Long?): Long {
    val now = System.currentTimeMillis()
    val cal = Calendar.getInstance()
    if (lastForPage != null && lastForPage > 0) {
        cal.timeInMillis = lastForPage
        cal.add(Calendar.DAY_OF_YEAR, 1)
    } else {
        cal.set(Calendar.HOUR_OF_DAY, 9)
        cal.set(Calendar.MINUTE, 0)
    }
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    while (cal.timeInMillis < now + 5 * 60_000L) cal.add(Calendar.DAY_OF_YEAR, 1)
    return cal.timeInMillis
}

// ───────────────────────── shared UI pieces ─────────────────────────

@Composable
private fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        content = content
    )
}

@Composable
private fun StatusChip(text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(50)) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(verticalAlignment = Alignment.Top) {
        Text(label, Modifier.width(56.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = valueColor)
    }
}

// ───────────────────────── app shell ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PosterApp(dao: PosterDao, tokenStore: TokenStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val queue by dao.observeQueue().collectAsStateWithLifecycle(initialValue = emptyList())
    val logs by dao.observeLogs().collectAsStateWithLifecycle(initialValue = emptyList())
    val pages by dao.observePages().collectAsStateWithLifecycle(initialValue = emptyList())
    val savedSettings by dao.observeSettings().collectAsStateWithLifecycle(initialValue = null)
    val settings = savedSettings ?: AppSettings()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(Unit) {
        if (dao.getSettings() == null) dao.saveSettings(AppSettings())
        // make sure every scheduled video still has its background job
        withContext(Dispatchers.IO) { PosterScheduler.restoreAll(context.applicationContext, dao) }
    }
    val notify: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }
    val saveSettings: (AppSettings) -> Unit = { updated -> scope.launch { dao.saveSettings(updated) } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Page Auto Poster", fontWeight = FontWeight.Bold)
                        Text("Schedule videos & Reels per Page", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.75f))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Brand.Navy, titleContentColor = Color.White)
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.DateRange, null) }, label = { Text("Schedule") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Pages") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.List, null) }, label = { Text("History") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        }
    ) { padding ->
        when (tab) {
            0 -> QueueScreen(Modifier.padding(padding), dao, queue, logs, pages, settings, saveSettings, notify)
            1 -> PagesScreen(Modifier.padding(padding), dao, tokenStore, pages, queue)
            2 -> LogsScreen(Modifier.padding(padding), logs)
            else -> SettingsScreen(Modifier.padding(padding), settings, saveSettings) {
                runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    .onFailure { notify("Open Android Settings > Apps > Page Auto Poster > Battery") }
            }
        }
    }
}

// ───────────────────────── Schedule (queue) tab ─────────────────────────

@Composable
private fun QueueScreen(
    modifier: Modifier,
    dao: PosterDao,
    queue: List<QueueItem>,
    logs: List<PostLog>,
    pages: List<SavedPage>,
    settings: AppSettings,
    onSettings: (AppSettings) -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editor by remember { mutableStateOf<QueueItem?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            catch (_: SecurityException) { }
            val name = try {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
                }
            } catch (_: Exception) { null } ?: "Video ${System.currentTimeMillis()}"
            editor = QueueItem(
                uri = uri.toString(), displayName = name, postType = settings.defaultPostType,
                title = name.substringBeforeLast('.', name), description = "",
                pageId = pages.firstOrNull()?.pageId.orEmpty()
            )
        }
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 14.dp, bottom = 96.dp)
        ) {
            item {
                SectionTitle(
                    "Posting schedule",
                    "${queue.count { it.scheduledAt > 0 }} scheduled · ${queue.count { it.scheduledAt == 0L }} draft · ${pages.size} Page${if (pages.size == 1) "" else "s"}"
                )
            }
            if (settings.dryRun) {
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Dry Run is ON", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer)
                                Text("Videos will NOT be uploaded to Facebook. Turn it off for real posting.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                            }
                            Switch(checked = true, onCheckedChange = { onSettings(settings.copy(dryRun = false)) })
                        }
                    }
                }
            }
            if (pages.isEmpty()) {
                item {
                    AppCard(Modifier.fillMaxWidth()) {
                        Text("Add your Facebook Pages first (Pages tab). Then every video can be sent to a different Page at its own time.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (queue.isEmpty()) {
                item {
                    AppCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp)) {
                            Text("Nothing scheduled yet", fontWeight = FontWeight.SemiBold)
                            Text("Tap “Add video”, choose the Page, date and time. It is saved as a draft/schedule and uploads automatically.", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            items(queue, key = { it.id }) { item ->
                val failed = logs.any { it.queueItemId == item.id && it.status == "FAILED" }
                QueueCard(
                    item = item,
                    pageName = pages.firstOrNull { it.pageId == item.pageId }?.name,
                    failed = failed,
                    onEdit = { editor = item },
                    onPost = {
                        if (!settings.dryRun && item.pageId.isBlank()) onMessage("Choose a Page first (tap Edit).")
                        else { PosterScheduler.enqueueNow(context, item.id); onMessage("${item.displayName} is uploading now") }
                    },
                    onDelete = {
                        scope.launch {
                            PosterScheduler.cancel(context, item.id)
                            dao.deleteItem(item.id)
                            onMessage("Removed")
                        }
                    }
                )
            }
        }
        ExtendedFloatingActionButton(
            onClick = {
                if (pages.isEmpty()) onMessage("Add a Facebook Page first (Pages tab).")
                else picker.launch(arrayOf("video/mp4", "video/quicktime", "video/*"))
            },
            icon = { Icon(Icons.Default.Add, null) },
            text = { Text("Add video") },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        )
    }

    editor?.let { current ->
        ItemEditorDialog(
            item = current, pages = pages, dao = dao,
            onDismiss = { editor = null },
            onSave = { saved ->
                editor = null
                scope.launch {
                    val id = if (saved.id == 0L) dao.insertItem(saved) else { dao.updateItem(saved); saved.id }
                    if (saved.scheduledAt > 0) {
                        PosterScheduler.schedule(context, id, saved.scheduledAt)
                        onMessage("Scheduled for ${formatTime(saved.scheduledAt)}")
                    } else {
                        PosterScheduler.cancel(context, id)
                        onMessage("Saved as draft")
                    }
                }
            }
        )
    }
}

@Composable
private fun QueueCard(
    item: QueueItem,
    pageName: String?,
    failed: Boolean,
    onEdit: () -> Unit,
    onPost: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.displayName, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(item.postType, style = MaterialTheme.typography.labelMedium, color = scheme.secondary)
                }
                Spacer(Modifier.width(8.dp))
                when {
                    failed -> StatusChip("Failed", scheme.errorContainer, scheme.onErrorContainer)
                    item.scheduledAt > 0 -> StatusChip("Scheduled", scheme.primaryContainer, scheme.onPrimaryContainer)
                    else -> StatusChip("Draft", scheme.surfaceVariant, scheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
            InfoRow("Page", pageName ?: "Not selected", if (pageName == null) scheme.error else scheme.onSurface)
            InfoRow("When", if (item.scheduledAt > 0) formatTime(item.scheduledAt) else "Not scheduled (draft)")
            if (item.description.isNotBlank()) {
                Text(item.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (failed) Text("Last attempt failed — check History, then retry.", color = scheme.error, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onPost, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text(if (failed) "Retry now" else "Post now")
                }
                OutlinedButton(onClick = onEdit) { Icon(Icons.Default.Edit, null); Spacer(Modifier.width(4.dp)); Text("Edit") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Delete", tint = scheme.error) }
            }
        }
    }
}

/** Opens right after choosing a video (or tapping Edit): pick Page, type, caption, date & time. */
@Composable
private fun ItemEditorDialog(
    item: QueueItem,
    pages: List<SavedPage>,
    dao: PosterDao,
    onDismiss: () -> Unit,
    onSave: (QueueItem) -> Unit
) {
    val context = LocalContext.current
    var pageId by remember { mutableStateOf(item.pageId) }
    var postType by remember { mutableStateOf(item.postType) }
    var title by remember { mutableStateOf(item.title) }
    var description by remember { mutableStateOf(item.description) }
    var scheduledAt by remember { mutableLongStateOf(item.scheduledAt) }
    var touched by remember { mutableStateOf(item.scheduledAt > 0) }
    var error by remember { mutableStateOf("") }
    var pageMenu by remember { mutableStateOf(false) }
    var typeMenu by remember { mutableStateOf(false) }

    // Until the user picks a time, suggest the next free day for the chosen Page.
    LaunchedEffect(pageId) {
        if (!touched && pageId.isNotBlank()) scheduledAt = suggestTime(dao.lastScheduledFor(pageId))
    }

    fun pickDateTime() {
        val base = Calendar.getInstance().apply { timeInMillis = if (scheduledAt > 0) scheduledAt else System.currentTimeMillis() }
        DatePickerDialog(context, { _, year, month, day ->
            TimePickerDialog(context, { _, hour, minute ->
                val chosen = Calendar.getInstance().apply {
                    set(year, month, day, hour, minute, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                scheduledAt = chosen.timeInMillis
                touched = true
                error = ""
            }, base.get(Calendar.HOUR_OF_DAY), base.get(Calendar.MINUTE), false).show()
        }, base.get(Calendar.YEAR), base.get(Calendar.MONTH), base.get(Calendar.DAY_OF_MONTH)).show()
    }

    fun build(at: Long) = item.copy(pageId = pageId, postType = postType, title = title, description = description, scheduledAt = at)

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp)
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (item.id == 0L) "New video" else "Edit video", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(item.displayName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)

                Text("Post to which Page?", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Box {
                    OutlinedButton(onClick = { pageMenu = true }, modifier = Modifier.fillMaxWidth(), enabled = pages.isNotEmpty()) {
                        Text(pages.firstOrNull { it.pageId == pageId }?.name ?: "Select Page", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(expanded = pageMenu, onDismissRequest = { pageMenu = false }) {
                        pages.forEach { page ->
                            DropdownMenuItem(text = { Text(page.name) }, onClick = { pageId = page.pageId; pageMenu = false; error = "" })
                        }
                    }
                }

                Text("When should it upload?", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                OutlinedButton(onClick = { pickDateTime() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.DateRange, null); Spacer(Modifier.width(8.dp))
                    Text(if (scheduledAt > 0) formatTime(scheduledAt) else "Pick date & time")
                }

                Box {
                    OutlinedButton(onClick = { typeMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Post type · $postType") }
                    DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                        listOf("Reel", "Standard Video").forEach { type ->
                            DropdownMenuItem(text = { Text(type) }, onClick = { postType = type; typeMenu = false })
                        }
                    }
                }
                if (postType == "Standard Video") {
                    OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                OutlinedTextField(description, { description = it }, label = { Text("Caption / hashtags") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5)

                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

                Button(
                    onClick = {
                        when {
                            pageId.isBlank() -> error = "Select a Page first."
                            scheduledAt <= System.currentTimeMillis() -> error = "Pick a time in the future."
                            else -> onSave(build(scheduledAt))
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Schedule upload") }
                OutlinedButton(
                    onClick = { if (pageId.isBlank()) error = "Select a Page first." else onSave(build(0L)) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save as draft (no time yet)") }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }
}

// ───────────────────────── Pages tab ─────────────────────────

@Composable
private fun PagesScreen(
    modifier: Modifier,
    dao: PosterDao,
    tokenStore: TokenStore,
    pages: List<SavedPage>,
    queue: List<QueueItem>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var userToken by remember { mutableStateOf("") }
    var importStatus by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var manualId by remember { mutableStateOf("") }
    var manualToken by remember { mutableStateOf("") }
    var manualStatus by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionTitle("Facebook Pages", "Save as many Pages as you like. Every video chooses its own Page and time.")

        AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Saved Pages (${pages.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (pages.isEmpty()) Text("No Pages saved yet. Add one below.", style = MaterialTheme.typography.bodySmall)
                pages.forEach { page ->
                    val count = queue.count { it.pageId == page.pageId }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(page.name, fontWeight = FontWeight.SemiBold)
                            Text("ID ${page.pageId} · $count video${if (count == 1) "" else "s"} queued", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(
                            enabled = count == 0,
                            onClick = { scope.launch { dao.deletePage(page.pageId); tokenStore.deletePageToken(page.pageId) } }
                        ) { Icon(Icons.Default.Delete, "Remove Page", tint = if (count == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline) }
                    }
                    HorizontalDivider()
                }
                if (pages.any { p -> queue.any { it.pageId == p.pageId } }) {
                    Text("A Page with queued videos cannot be removed until those videos are posted or deleted.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add one Page", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Enter the Page ID and that Page's Access Token. The token is stored encrypted on this phone. Repeat for each Page.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(manualId, { manualId = it }, label = { Text("Page ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(manualToken, { manualToken = it }, label = { Text("Page Access Token") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
                Button(
                    enabled = !adding,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val id = manualId.trim(); val token = manualToken.trim()
                        if (id.isBlank() || token.isBlank()) { manualStatus = "Enter both Page ID and Page Access Token." }
                        else scope.launch {
                            adding = true; manualStatus = "Checking with Facebook…"
                            val result = withContext(Dispatchers.IO) { runCatching { GraphApi(context.contentResolver).fetchPage(id, token) } }
                            result.onSuccess { page ->
                                dao.savePage(SavedPage(pageId = page.id, name = page.name))
                                tokenStore.savePageToken(page.id, page.accessToken)
                                manualStatus = "Saved “${page.name}”."
                                manualId = ""; manualToken = ""
                            }.onFailure { manualStatus = it.message ?: "Could not verify this Page." }
                            adding = false
                        }
                    }
                ) { Text(if (adding) "Checking…" else "Verify & save Page") }
                if (manualStatus.isNotBlank()) Text(manualStatus, style = MaterialTheme.typography.bodySmall)
            }
        }

        AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Import all Pages at once", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Paste a User Access Token from Graph API Explorer (pages_show_list, pages_read_engagement, pages_manage_posts). All Pages you approved are saved together, each with its own token.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(userToken, { userToken = it }, label = { Text("User Access Token") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
                Button(
                    enabled = !importing,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val supplied = userToken.trim()
                        if (supplied.isBlank()) { importStatus = "Paste the User Access Token first." }
                        else scope.launch {
                            importing = true; importStatus = "Loading Pages from Meta…"
                            val result = withContext(Dispatchers.IO) { runCatching { GraphApi(context.contentResolver).listManagedPages(supplied) } }
                            result.onSuccess { managed ->
                                managed.forEach { page ->
                                    dao.savePage(SavedPage(pageId = page.id, name = page.name))
                                    tokenStore.savePageToken(page.id, page.accessToken)
                                }
                                importStatus = "Saved ${managed.size} Page(s)."
                                userToken = ""
                            }.onFailure { importStatus = it.message ?: "Could not load Pages. Check token and permissions." }
                            importing = false
                        }
                    }
                ) { Text(if (importing) "Importing…" else "Import / Refresh Pages") }
                if (importStatus.isNotBlank()) Text(importStatus, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

// ───────────────────────── Settings tab ─────────────────────────

@Composable
private fun SettingsScreen(modifier: Modifier, settings: AppSettings, onSettings: (AppSettings) -> Unit, onBattery: () -> Unit) {
    var typeExpanded by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionTitle("Settings")
        AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Dry Run (test mode)", fontWeight = FontWeight.SemiBold)
                        Text("ON: simulate only, nothing is sent to Facebook.\nOFF: videos really upload at their scheduled time.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(settings.dryRun, { onSettings(settings.copy(dryRun = it)) })
                }
                HorizontalDivider()
                Box {
                    OutlinedButton(onClick = { typeExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Default post type · ${settings.defaultPostType}") }
                    DropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                        listOf("Reel", "Standard Video").forEach { type ->
                            DropdownMenuItem(text = { Text(type) }, onClick = { onSettings(settings.copy(defaultPostType = type)); typeExpanded = false })
                        }
                    }
                }
                Text("Changes here are saved automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Reliable background uploads", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Scheduled videos upload even when the app is closed, as long as the phone has internet. Android may delay background work to save battery, so set this app to Unrestricted battery use.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onBattery, modifier = Modifier.fillMaxWidth()) { Text("Battery optimization settings") }
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Token help", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Tokens can expire or be revoked by Meta. If an upload fails with an authorization error, generate a fresh token and add/import the Page again. Never share your tokens.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

// ───────────────────────── History tab ─────────────────────────

@Composable
private fun LogsScreen(modifier: Modifier, logs: List<PostLog>) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(14.dp))
        SectionTitle("Post history")
        if (logs.isEmpty()) Text("No attempts recorded yet. Scheduled and manual attempts will appear here.", modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 18.dp)) {
            items(logs, key = { it.id }) { log ->
                AppCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when (log.status) {
                                "FAILED" -> StatusChip("FAILED", scheme.errorContainer, scheme.onErrorContainer)
                                "SUCCESS" -> StatusChip("SUCCESS", scheme.secondaryContainer, scheme.onSecondaryContainer)
                                else -> StatusChip(log.status, scheme.tertiaryContainer, scheme.onTertiaryContainer)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(log.attemptType, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                            Spacer(Modifier.weight(1f))
                            Text(formatTime(log.createdAt), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        }
                        Text(log.itemName, fontWeight = FontWeight.SemiBold)
                        if (!log.facebookId.isNullOrBlank()) Text("Facebook ID: ${log.facebookId}", style = MaterialTheme.typography.bodySmall)
                        if (log.message.isNotBlank()) Text(log.message, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
