package com.noop.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.ai.ReportExtractor
import com.noop.ai.ReportFiles
import com.noop.nutrition.NutritionCoach
import com.noop.nutrition.NutritionCoachSession
import com.noop.nutrition.NutritionStore
import kotlinx.coroutines.launch
import java.io.File

/**
 * The food coach chat: snap or pick a meal photo, or just type ("2 rotis and dal for lunch"), and Claude
 * works out the calories and macros, asks about portions if it can't tell, and logs it. It can also change
 * or delete earlier entries when asked. Every change it makes shows as a card with Undo.
 */
@Composable
internal fun NutritionCoachTab(viewModel: AppViewModel, openCameraRequest: Int, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages by NutritionCoachSession.ui.collectAsStateWithLifecycle()
    val busy by NutritionCoachSession.busy.collectAsStateWithLifecycle()
    val error by NutritionCoachSession.error.collectAsStateWithLifecycle()
    val failedText by NutritionCoachSession.lastFailedText.collectAsStateWithLifecycle()
    val changes by NutritionStore.changes.collectAsStateWithLifecycle()
    val hasKey = remember(changes) { NutritionStore.anthropicKey(context) != null }

    var input by rememberSaveable { mutableStateOf("") }
    // Fork: several photos per message (up to NutritionCoach.MAX_PHOTOS), in the order they were added.
    var pending by remember { mutableStateOf<List<Pair<ByteArray, Bitmap>>>(emptyList()) }
    var preparing by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var photoError by remember { mutableStateOf<String?>(null) }
    // When the earliest gallery photo was taken (from its EXIF), so the coach logs the meal at that time.
    var pendingTakenAt by remember { mutableStateOf<Long?>(null) }
    // Fork: the paperclip. A blood or scale report is reviewed and saved to the Lab Book; any other PDF or
    // text file waits here to go with the next message.
    var pendingFile by remember { mutableStateOf<NutritionCoach.CoachFile?>(null) }
    var readingFile by remember { mutableStateOf(false) }
    var fileInfo by remember { mutableStateOf<String?>(null) }
    var review by remember { mutableStateOf<ReportExtractor.Result?>(null) }

    fun loadPhotos(uris: List<Uri>, fromGallery: Boolean = false) {
        if (uris.isEmpty()) return
        val room = NutritionCoach.MAX_PHOTOS - pending.size
        photoError = null
        if (room <= 0) { photoError = "Up to ${NutritionCoach.MAX_PHOTOS} photos per message."; return }
        val take = uris.take(room)
        preparing = true
        scope.launch {
            var failed = 0
            for (uri in take) {
                if (fromGallery) photoTakenAt(context, uri)?.let { t -> pendingTakenAt = pendingTakenAt?.let { minOf(it, t) } ?: t }
                val prepared = NutritionCoach.prepareImage(context, uri)
                if (prepared == null) failed++ else pending = pending + prepared
            }
            preparing = false
            photoError = when {
                failed > 0 -> if (failed == 1) "Couldn't open one photo. Try another one." else "Couldn't open $failed photos. Try others."
                uris.size > take.size -> "Added ${take.size}: up to ${NutritionCoach.MAX_PHOTOS} photos per message."
                else -> null
            }
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(NutritionCoach.MAX_PHOTOS)) { uris ->
        loadPhotos(uris, fromGallery = true)
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        readingFile = true
        photoError = null
        fileInfo = null
        scope.launch {
            try {
                val o = ReportExtractor.extractAuto(context, uri)
                val img = o.image
                val f = o.file
                when {
                    o.result != null -> review = o.result
                    img != null && pending.size < NutritionCoach.MAX_PHOTOS -> {
                        pending = pending + img
                        fileInfo = "Not a blood or scale report, so it's attached to your message as a photo."
                    }
                    f != null -> {
                        pendingFile = f
                        fileInfo = "Not a blood or scale report, so it's attached to your message for the coach to read."
                    }
                    else -> photoError = "Up to ${NutritionCoach.MAX_PHOTOS} photos per message."
                }
            } catch (e: Exception) {
                photoError = e.message ?: "Couldn't read that file."
            } finally {
                readingFile = false
            }
        }
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) loadPhotos(listOf(uri))
    }

    fun launchCamera() {
        val result = runCatching {
            val dir = File(context.cacheDir, "food").apply { mkdirs() }
            // Keep the cache small: only the latest few photos are needed.
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
            val file = File(dir, "meal_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            cameraUri = uri
            takePhoto.launch(uri)
        }
        if (result.isFailure) photoError = "No camera app available. Pick a photo from your gallery instead."
    }

    // "Snap a meal" on the Today tab lands here and opens the camera once.
    var handledCameraRequest by remember { mutableStateOf(0) }
    LaunchedEffect(openCameraRequest, hasKey) {
        if (openCameraRequest > handledCameraRequest && hasKey) {
            handledCameraRequest = openCameraRequest
            launchCamera()
        }
    }

    fun send(text: String) {
        if (busy) return
        val imgs = pending
        val files = listOfNotNull(pendingFile)
        if (text.isBlank() && imgs.isEmpty() && files.isEmpty()) return
        input = ""
        pending = emptyList()
        pendingFile = null
        fileInfo = null
        photoError = null
        val taken = pendingTakenAt?.takeIf { imgs.isNotEmpty() }
        pendingTakenAt = null
        val nowSec = System.currentTimeMillis() / 1000L
        // Only worth saying when the photo is older than a few minutes (and not from last month).
        val outText = if (taken != null && nowSec - taken in 15 * 60L..7 * 86400L) {
            val f = java.time.Instant.ofEpochSecond(taken).atZone(NutritionStore.zone())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            "[${if (imgs.size > 1) "Earliest photo" else "Photo"} taken $f] $text".trim()
        } else text
        NutritionCoachSession.lastFailedText.value = null
        NutritionCoachSession.activeStrapId = viewModel.activeStrapId
        NutritionCoachSession.scope.launch { NutritionCoach.send(context.applicationContext, viewModel.repo, outText, imgs, files) }
    }

    review?.let { r ->
        LabReportReviewDialog(
            result = r,
            onDismiss = { ReportFiles.discard(context, r.reportId); review = null },
            onSave = { drafts, day, time ->
                review = null
                scope.launch {
                    val saved = runCatching { saveReport(context, viewModel, r, drafts, day, time) }.getOrElse {
                        photoError = "Couldn't save the report: ${it.message ?: "unknown error"}"
                        return@launch
                    }
                    val label = r.kind.label.lowercase(java.util.Locale.getDefault())
                    NutritionCoachSession.ui.value = NutritionCoachSession.ui.value + NutritionCoach.UiMsg(role = "note", text =
                        "Saved ${saved.rows.size} values from your $label report ($day) to the Lab Book. Your records, marker charts, " +
                            (if (r.kind == ReportExtractor.Kind.BLOOD) "Blood age " else "body composition ") + "and Fitness Age now use them." +
                            (if (saved.skipped > 0) " ${saved.skipped} were already saved." else ""))
                    // The next turn rebuilds the health picture so the coach sees the new Blood age and Fitness Age.
                    NutritionCoachSession.healthContextAt = 0L
                    if (saved.rows.isNotEmpty()) {
                        NutritionCoachSession.activeStrapId = viewModel.activeStrapId
                        NutritionCoachSession.scope.launch {
                            NutritionCoach.send(
                                context.applicationContext, viewModel.repo,
                                ReportExtractor.coachMessage(r.kind, day, saved.rows, saved.skipped),
                                displayText = "Here's my $label report from $day.",
                            )
                        }
                    }
                }
            },
        )
    }

    if (!hasKey) {
        NoopCard(padding = 20.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                    Text("Connect your Anthropic key", style = NoopType.headline, color = Palette.textPrimary)
                }
                Text(
                    "Your coach uses Claude with your own Anthropic API key. It logs meals from a photo, and answers questions about " +
                        "your sleep, recovery, heart rate, body composition, blood tests and weekly reports from your own data. " +
                        "Your key is stored encrypted on this phone. If you used the old Coach with an Anthropic key, it's picked up automatically.",
                    style = NoopType.subhead, color = Palette.textSecondary,
                )
                NoopButton(text = "Add API key", fullWidth = true, onClick = onOpenSettings)
                Text("You can still log food by hand on the Nutrition screen.", style = NoopType.caption, color = Palette.textTertiary)
            }
        }
        return
    }

    // ---- conversation
    if (messages.isEmpty()) {
        NoopCard(padding = 18.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                    Text("Your coach", style = NoopType.headline, color = Palette.textPrimary)
                }
                Text(
                    "Send a photo of a meal, or ask anything about your health data. Attach a blood test or smart-scale report " +
                        "(photo or PDF) with the paperclip and it's saved straight to your Lab Book. For example:",
                    style = NoopType.subhead, color = Palette.textSecondary,
                )
                listOf(
                    "2 rotis, dal and a bowl of rice for lunch",
                    "I drank a 500 ml bottle of water",
                    "Why was my sleep score low last night?",
                    "What's pushing my Fitness Age up?",
                    "Explain my latest blood test",
                    "How is my stand-up heart rate trending?",
                    "What should I change this week?",
                ).forEach { s ->
                    Text(
                        "“$s”",
                        style = NoopType.subhead, color = Palette.accent,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { input = s }.padding(vertical = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    } else {
        // Fork: "New chat" is the floating button CoachScreen pins over the chat, so it stays reachable.
        Text("Food and water the coach logs appear on the Nutrition screen. Reports you attach are saved to the Lab Book.",
            style = NoopType.caption, color = Palette.textTertiary)
        Spacer(Modifier.height(6.dp))
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        messages.forEach { m ->
            when (m.role) {
                "user" -> UserBubble(m)
                "note" -> Text(m.text, style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
                else -> AssistantBubble(m, onUndo = { ev ->
                    NutritionCoachSession.scope.launch { NutritionCoach.undo(context.applicationContext, viewModel.repo, ev) }
                })
            }
        }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(start = 6.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Palette.accent)
                Text("Thinking…", style = NoopType.subhead, color = Palette.textSecondary)
            }
        }
        if (error != null) {
            NoopCard(padding = 14.dp, tint = Palette.statusCritical.copy(alpha = 0.10f)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(error!!, style = NoopType.subhead, color = Palette.textPrimary)
                    Row {
                        if (failedText != null) {
                            TextButton(onClick = { input = failedText ?: ""; NutritionCoachSession.error.value = null }) { Text("Put my message back", color = Palette.accent) }
                        }
                        if (error!!.contains("API key")) {
                            TextButton(onClick = onOpenSettings) { Text("Settings", color = Palette.accent) }
                        }
                        TextButton(onClick = { NutritionCoachSession.error.value = null }) { Text("Dismiss", color = Palette.textTertiary) }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- composer
    NoopCard(padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preparing || readingFile) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Palette.accent)
                    Text(if (readingFile) "Reading the file…" else "Preparing photo…", style = NoopType.caption, color = Palette.textSecondary)
                }
            }
            photoError?.let { Text(it, style = NoopType.caption, color = Palette.statusCritical) }
            fileInfo?.let { Text(it, style = NoopType.caption, color = Palette.textTertiary) }
            pendingFile?.let { f ->
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Palette.surfaceRaised).padding(start = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Description, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(f.name, style = NoopType.subhead, color = Palette.textPrimary, maxLines = 1,
                        modifier = Modifier.widthIn(max = 220.dp))
                    IconButton(onClick = { pendingFile = null; fileInfo = null }) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove ${f.name}", tint = Palette.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
            if (pending.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pending.forEachIndexed { i, (_, thumb) ->
                        Box {
                            Image(
                                bitmap = thumb.asImageBitmap(), contentDescription = "Photo ${i + 1} to send",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(if (pending.size == 1) 96.dp else 80.dp).clip(RoundedCornerShape(12.dp)),
                            )
                            IconButton(
                                onClick = { pending = pending.filterIndexed { j, _ -> j != i }; if (pending.isEmpty()) pendingTakenAt = null },
                                modifier = Modifier.align(Alignment.TopEnd).size(28.dp).clip(RoundedCornerShape(50)).background(Palette.surfaceBase.copy(alpha = 0.7f)),
                            ) { Icon(Icons.Filled.Close, contentDescription = "Remove photo ${i + 1}", tint = Palette.textPrimary, modifier = Modifier.size(16.dp)) }
                        }
                    }
                }
                if (pending.size > 1) Text("${pending.size} of ${NutritionCoach.MAX_PHOTOS} photos. They go in one message, so the coach can read them together.",
                    style = NoopType.caption, color = Palette.textTertiary)
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(2000) },
                placeholder = { Text(when {
                    pendingFile != null -> "What should the coach do with this file?"
                    pending.isNotEmpty() -> "Add details (optional): portion, oil, what you left…"
                    else -> "Describe a meal, or ask about your sleep, body or tests"
                }, style = NoopType.body, color = Palette.textTertiary) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                textStyle = NoopType.body.copy(color = Palette.textPrimary),
                maxLines = 5,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val roomForMore = pending.size < NutritionCoach.MAX_PHOTOS
                IconButton(enabled = !busy && !preparing && roomForMore, onClick = { launchCamera() }) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = "Take a photo", tint = Palette.accent)
                }
                IconButton(enabled = !busy && !preparing && roomForMore, onClick = {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Icon(Icons.Filled.Photo, contentDescription = "Pick photos", tint = Palette.accent) }
                // Fork: blood test, smart-scale report, or any PDF / text file.
                IconButton(enabled = !busy && !preparing && !readingFile && pendingFile == null, onClick = {
                    pickFile.launch(arrayOf("application/pdf", "image/*", "text/plain", "text/csv"))
                }) { Icon(Icons.Filled.AttachFile, contentDescription = "Attach a report or file", tint = Palette.accent) }
                Spacer(Modifier.weight(1f))
                val canSend = !busy && !preparing && !readingFile && (input.isNotBlank() || pending.isNotEmpty() || pendingFile != null)
                NoopButton(text = "Send", leadingIcon = Icons.AutoMirrored.Filled.Send, enabled = canSend) { send(input) }
            }
        }
    }
}

@Composable
private fun UserBubble(m: NutritionCoach.UiMsg) {
    Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.accent.copy(alpha = 0.22f))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (m.images.size == 1) {
                Image(bitmap = m.images[0].asImageBitmap(), contentDescription = "Meal photo", contentScale = ContentScale.Crop,
                    modifier = Modifier.width(200.dp).height(150.dp).clip(RoundedCornerShape(10.dp)))
            } else if (m.images.size > 1) {
                // Fork: several photos as a small grid, three to a row.
                m.images.chunked(3).forEachIndexed { r, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEachIndexed { c, bmp ->
                            Image(bitmap = bmp.asImageBitmap(), contentDescription = "Photo ${r * 3 + c + 1}", contentScale = ContentScale.Crop,
                                modifier = Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)))
                        }
                    }
                }
            }
            m.files.forEach { name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Description, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(name, style = NoopType.subhead, color = Palette.textPrimary, maxLines = 1)
                }
            }
            if (m.text.isNotBlank()) Text(m.text, style = NoopType.body, color = Palette.textPrimary)
        }
    }
}

@Composable
private fun AssistantBubble(m: NutritionCoach.UiMsg, onUndo: (NutritionCoach.CoachEvent) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (m.text.isNotBlank()) {
            Box(
                Modifier
                    .widthIn(max = 330.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Palette.surfaceRaised.copy(alpha = 0.9f))
                    .padding(12.dp),
            ) { CoachMarkdown(m.text) }
        }
        m.events.forEach { ev -> EventCard(ev, onUndo) }
    }
}

@Composable
private fun EventCard(ev: NutritionCoach.CoachEvent, onUndo: (NutritionCoach.CoachEvent) -> Unit) {
    val icon = when (ev.kind) {
        NutritionCoach.EventKind.FOOD_ADDED -> Icons.Filled.Restaurant
        NutritionCoach.EventKind.FOOD_UPDATED -> Icons.Filled.Edit
        NutritionCoach.EventKind.FOOD_DELETED, NutritionCoach.EventKind.WATER_DELETED -> Icons.Filled.Delete
        NutritionCoach.EventKind.WATER_ADDED -> Icons.Filled.WaterDrop
        NutritionCoach.EventKind.CAFFEINE_ADDED -> Icons.Filled.Coffee
        NutritionCoach.EventKind.SYMPTOM_ADDED -> Icons.Filled.Psychology
        NutritionCoach.EventKind.SYMPTOM_DELETED -> Icons.Filled.Delete
        NutritionCoach.EventKind.HABIT_TICKED -> Icons.Filled.CheckCircle
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.statusPositive.copy(alpha = if (ev.undone) 0.04f else 0.10f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (ev.undone) Palette.textTertiary else Palette.statusPositive, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(if (ev.undone) "Undone: ${ev.title}" else ev.title, style = NoopType.subhead, color = if (ev.undone) Palette.textTertiary else Palette.textPrimary)
            Text(ev.detail, style = NoopType.caption, color = Palette.textTertiary)
        }
        if (!ev.undone) TextButton(onClick = { onUndo(ev) }) { Text("Undo", color = Palette.accent) }
    }
}


/** The photo's capture time from EXIF (local wall-clock time), or null if it has none. */
private suspend fun photoTakenAt(context: android.content.Context, uri: Uri): Long? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = android.media.ExifInterface(stream)
                val raw = exif.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(android.media.ExifInterface.TAG_DATETIME)
                    ?: return@use null
                java.time.LocalDateTime.parse(raw.trim(), java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
                    .atZone(NutritionStore.zone()).toEpochSecond()
                    .takeIf { it <= System.currentTimeMillis() / 1000L + 300 }
            }
        }.getOrNull()
    }
