package dev.mahim.marchix

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.WindowScope
import androidx.compose.foundation.window.WindowDraggableArea
import kotlinx.coroutines.launch
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.text.DateFormat
import java.util.Date
import javax.imageio.ImageIO

private data class MenuState(val entry: FileEntry, val x: Float, val y: Float)

@Composable
fun WindowScope.FileExplorerScreen(
    windowState: WindowState,
    onClose: () -> Unit
) {
    val engine = remember { WindowsFileEngine() }
    val scope = rememberCoroutineScope()
    var currentPath by remember { mutableStateOf(Path.of(System.getProperty("user.home"))) }
    var zipArchive by remember { mutableStateOf<Path?>(null) }
    val searchFocusRequester = remember { FocusRequester() }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var drives by remember { mutableStateOf<List<DriveInfo>>(emptyList()) }
    var quick by remember { mutableStateOf<List<QuickLocation>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<Path>>(emptySet()) }
    var ctrlHeld by remember { mutableStateOf(false) }
    var shiftHeld by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<Path?>(null) }
    var clipboard by remember { mutableStateOf<List<Path>>(emptyList()) }
    var cutMode by remember { mutableStateOf(false) }
    var gridMode by remember { mutableStateOf(false) }
    var sidebarOpen by remember { mutableStateOf(true) }
    var previewOpen by remember { mutableStateOf(false) }
    var addressEdit by remember { mutableStateOf(false) }
    var addressText by remember { mutableStateOf(currentPath.toString()) }
    var search by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf<MenuState?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var dialogValue by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Ready") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var previewText by remember { mutableStateOf<String?>(null) }
    var previewImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var history by remember { mutableStateOf<List<Path>>(emptyList()) }
    var showHidden by remember { mutableStateOf(false) }
    var sortBy by remember { mutableStateOf("Name") }

    fun refresh(path: Path = currentPath, pushHistory: Boolean = false) {
        scope.launch {
            busy = true
            try {
                if (pushHistory && path != currentPath) history = history + currentPath
                currentPath = path.toAbsolutePath().normalize()
                addressText = currentPath.toString()
                entries = if (zipArchive != null && zipArchive == currentPath) engine.archiveBrowse(zipArchive!!) else engine.list(currentPath, showHidden)
                selected = emptySet(); anchor = null; menu = null
                previewText = null; previewImage = null
                status = "${entries.size} items"
            } catch (e: Exception) {
                status = e.message ?: "Unable to open folder"
            } finally { busy = false }
        }
    }

    LaunchedEffect(Unit) {
        drives = engine.drives()
        quick = engine.quickLocations()
        refresh(currentPath)
    }
    LaunchedEffect(showHidden, sortBy) {
        if (entries.isNotEmpty()) {
            try {
                val loaded = engine.list(currentPath, showHidden)
                entries = when (sortBy) {
                    "Date" -> loaded.sortedByDescending { it.modifiedMillis }
                    "Size" -> loaded.sortedByDescending { it.size }
                    "Type" -> loaded.sortedBy { it.extension }
                    else -> loaded
                }
            } catch (_: Exception) { }
        }
    }

    fun choose(entry: FileEntry, ctrl: Boolean, shift: Boolean) {
        selected = when {
            shift && anchor != null -> {
                val a = entries.indexOfFirst { it.path == anchor }
                val b = entries.indexOfFirst { it.path == entry.path }
                if (a >= 0 && b >= 0) entries.subList(minOf(a,b), maxOf(a,b)+1).map { it.path }.toSet() else setOf(entry.path)
            }
            ctrl -> if (entry.path in selected) selected - entry.path else selected + entry.path
            else -> setOf(entry.path)
        }
        if (!shift) anchor = entry.path
        val chosen = entries.firstOrNull { it.path == entry.path }
        previewText = null; previewImage = null
        if (chosen != null && !chosen.isDirectory) {
            scope.launch {
                try {
                    if (chosen.extension == "apk") {
                        previewText = withContextIo { ApkToolkit.inspect(chosen.path) }
                    } else if (chosen.extension in setOf("txt","md","log","json","xml","kt","java","ini","cfg","properties","csv")) {
                        previewText = withContextIo { Files.newBufferedReader(chosen.path).use { it.readText().take(12000) } }
                    } else if (chosen.extension in setOf("png","jpg","jpeg","bmp","gif")) {
                        previewImage = withContextIo { ImageIO.read(chosen.path.toFile())?.toComposeImageBitmap() }
                    } else if (chosen.extension == "pdf") {
                        previewText = withContextIo { MediaToolkit.readPdfText(chosen.path) }
                        previewImage = withContextIo { MediaToolkit.renderPdfFirstPage(chosen.path).toComposeImageBitmap() }
                    }
                } catch (_: Exception) { }
            }
        }
    }

    fun selectedPaths(): List<Path> = entries.filter { it.path in selected }.map { it.path }

    fun perform(action: String, target: FileEntry? = null) {
        val paths = target?.let { listOf(it.path) } ?: selectedPaths()
        scope.launch {
            try {
                when (action) {
                    "copy", "cut" -> {
                        clipboard = paths; cutMode = action == "cut"
                        status = "${paths.size} item(s) ${if (cutMode) "cut" else "copied"}"
                    }
                    "paste" -> {
                        if (clipboard.isEmpty()) return@launch
                        pathsLoop@ for (p in clipboard) {
                            if (cutMode) engine.move(p, currentPath) else engine.copy(p, currentPath)
                        }
                        if (cutMode) clipboard = emptyList()
                        refresh(currentPath)
                    }
                    "trash", "permanent" -> {
                        paths.forEach { engine.delete(it, action == "permanent") }
                        refresh(currentPath)
                    }
                    "new-folder" -> { engine.createFolder(currentPath, dialogValue); dialog = null; refresh(currentPath) }
                    "new-file" -> { engine.createFile(currentPath, dialogValue); dialog = null; refresh(currentPath) }
                    "rename" -> {
                        val p = paths.firstOrNull() ?: return@launch
                        engine.rename(p, dialogValue); dialog = null; refresh(currentPath)
                    }
                    "extract" -> {
                        val p = if (zipArchive != null) zipArchive!! else paths.firstOrNull() ?: return@launch
                        val destination = if (zipArchive != null) zipArchive!!.parent ?: currentPath else currentPath
                        busy = true; progress = 0
                        engine.extractArchive(p, destination) { progress = it }
                        zipArchive = null
                        refresh(destination)
                    }
                    "zip" -> {
                        val output = currentPath.resolve(dialogValue.ifBlank { "Archive.zip" })
                        busy = true; progress = 0
                        engine.createZip(paths, output) { progress = it }
                        dialog = null; refresh(currentPath)
                    }
                    "install-apk" -> {
                        val p = paths.firstOrNull() ?: return@launch
                        status = ApkToolkit.install(p)
                    }
                    "open" -> {
                        val p = paths.firstOrNull() ?: return@launch
                        if (Files.isDirectory(p)) refresh(p, true) else engine.open(p)
                    }
                }
            } catch (e: Exception) {
                status = e.message ?: "Operation failed"
            } finally { busy = false }
        }
    }

    fun openEntry(entry: FileEntry) {
        if (zipArchive != null) {
            status = "Archive entries are shown read-only. Use Extract to unpack the archive."
        } else if (entry.isDirectory) refresh(entry.path, true)
        else if (ArchiveEngine.supports(entry.extension)) {
            scope.launch {
                try {
                    busy = true
                    zipArchive = entry.path
                    currentPath = entry.path
                    addressText = "Archive: " + entry.path
                    entries = engine.archiveBrowse(entry.path)
                    selected = emptySet()
                    status = entries.size.toString() + " archive entries"
                } catch (e: Exception) {
                    zipArchive = null
                    status = e.message ?: "Cannot read archive"
                } finally { busy = false }
            }
        } else perform("open", entry)
    }

    val filtered = entries.filter { it.name.contains(search, true) }
    val density = LocalDensity.current
    val sidebarWidth by animateDpAsState(if (sidebarOpen) 238.dp else 0.dp, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), label = "sidebar")
    val previewWidth by animateDpAsState(if (previewOpen) 270.dp else 0.dp, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), label = "preview")

    Box(
        Modifier.fillMaxSize().background(Color(0xFFF3F6FA), RoundedCornerShape(18.dp))
            .border(1.dp, Color(0xFFE3EAF2), RoundedCornerShape(18.dp))
            .onPreviewKeyEvent { event ->
                if (event.key == Key.CtrlLeft || event.key == Key.CtrlRight) { ctrlHeld = event.type == KeyEventType.KeyDown; return@onPreviewKeyEvent true }
                if (event.key == Key.ShiftLeft || event.key == Key.ShiftRight) { shiftHeld = event.type == KeyEventType.KeyDown; return@onPreviewKeyEvent true }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val ctrl = event.isCtrlPressed
                when {
                    ctrl && event.key == Key.C -> { perform("copy"); true }
                    ctrl && event.key == Key.X -> { perform("cut"); true }
                    ctrl && event.key == Key.V -> { perform("paste"); true }
                    ctrl && event.key == Key.F -> { searchFocusRequester.requestFocus(); true }
                    ctrl && event.key == Key.A -> { selected = filtered.map { it.path }.toSet(); true }
                    event.key == Key.Delete && event.isShiftPressed -> { perform("permanent"); true }
                    event.key == Key.Delete -> { perform("trash"); true }
                    event.key == Key.F5 -> { refresh(currentPath); true }
                    event.key == Key.Backspace -> {
                        if (zipArchive != null) { val parent = zipArchive!!.parent; zipArchive = null; if (parent != null) refresh(parent) }
                        else currentPath.parent?.let { refresh(it, true) }
                        true
                    }
                    event.isAltPressed && event.key == Key.DirectionLeft -> { history.lastOrNull()?.let { history = history.dropLast(1); refresh(it) }; true }
                    event.key == Key.F2 && selected.isNotEmpty() -> { dialogValue = selected.first().fileName.toString(); dialog = "rename"; true }
                    else -> false
                }
            }
    ) {
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            WindowDraggableArea {
                Row(
                    Modifier.fillMaxWidth().height(54.dp).background(Color(0xFFFFFFFF), RoundedCornerShape(topStart = 13.dp, topEnd = 13.dp))
                        .border(1.dp, GlassBorder, RoundedCornerShape(topStart = 13.dp, topEnd = 13.dp)).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("MArchix", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(18.dp))
                    BasicTextField(
                        value = search, onValueChange = { search = it },
                        modifier = Modifier.weight(1f).widthIn(max = 440.dp).focusRequester(searchFocusRequester).background(Color(0xFFF0F4F8), RoundedCornerShape(9.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                        singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = GlassText, fontSize = 13.sp),
                        decorationBox = { inner -> if (search.isEmpty()) Text("Search this folder  (Ctrl+F)", color = GlassMuted, fontSize = 13.sp); inner() }
                    )
                    Spacer(Modifier.weight(1f))
                    TitleButton("—") { windowState.isMinimized = true }
                    TitleButton(if (windowState.placement == androidx.compose.ui.window.WindowPlacement.Maximized) "❐" else "□") {
                        windowState.placement = if (windowState.placement == androidx.compose.ui.window.WindowPlacement.Maximized) androidx.compose.ui.window.WindowPlacement.Floating else androidx.compose.ui.window.WindowPlacement.Maximized
                    }
                    TitleButton("×", Color(0xFFFF7777), onClose)
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sidebarWidth > 0.dp) {
                    GlassSurface(Modifier.width(sidebarWidth).fillMaxHeight()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Locations", color = GlassText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            IconButton(onClick = { sidebarOpen = false }) { Icon(Icons.Default.ChevronLeft, null, tint = GlassMuted) }
                        }
                        Text("QUICK ACCESS", color = GlassMuted, fontSize = 10.sp, modifier = Modifier.padding(vertical = 8.dp))
                        quick.forEach { q -> NavItem(q.name, q.path.toString()) { refresh(q.path, true) } }
                        Text("DRIVES", color = GlassMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
                        drives.forEach { d ->
                            Column(Modifier.fillMaxWidth().clickable { refresh(d.root, true) }.padding(vertical = 5.dp)) {
                                Text("▣  ${d.label}", color = GlassText, maxLines = 1)
                                Text("${d.root}  •  ${formatBytes(d.freeBytes)} free", color = GlassMuted, fontSize = 11.sp)
                                Spacer(Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = if (d.totalBytes > 0) ((d.totalBytes - d.freeBytes).toFloat() / d.totalBytes).coerceIn(0f,1f) else 0f,
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                    color = GlassAccent, backgroundColor = Color(0xFFE3EAF2)
                                )
                            }
                        }
                    }
                } else {
                    IconButton(onClick = { sidebarOpen = true }) { Icon(Icons.Default.Menu, null, tint = GlassText) }
                }

                GlassSurface(Modifier.weight(1f).fillMaxHeight()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (addressEdit) {
                            BasicTextField(addressText, { addressText = it }, Modifier.weight(1f).background(Color(0xFFF0F4F8), RoundedCornerShape(8.dp)).padding(9.dp), singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = GlassText))
                            TextButton(onClick = { runCatching { refresh(Path.of(addressText), true) }; addressEdit = false }) { Text("Go", color = GlassAccent) }
                        } else {
                            if (zipArchive != null) {
                                Text("Archive: " + zipArchive, color = GlassText, modifier = Modifier.weight(1f).clickable { addressText = zipArchive.toString(); addressEdit = true }, maxLines = 1)
                            } else {
                                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                                    val root = currentPath.root
                                    if (root != null) Text(root.toString(), color = GlassAccent, modifier = Modifier.clickable { refresh(root, true) })
                                    var cursor: Path? = root
                                    currentPath.forEach { part ->
                                        cursor = if (cursor == null) part else cursor!!.resolve(part)
                                        val segmentPath = cursor!!
                                        Text("  ›  " + part.toString(), color = GlassText, modifier = Modifier.clickable { refresh(segmentPath, true) }, maxLines = 1)
                                    }
                                }
                            }
                            IconButton(onClick = { addressEdit = true; addressText = currentPath.toString() }) { Icon(Icons.Default.Edit, null, tint = GlassMuted) }
                        }
                        IconButton(onClick = { gridMode = !gridMode }) { Icon(if (gridMode) Icons.Default.ViewList else Icons.Default.GridView, null, tint = GlassMuted) }
                        IconButton(onClick = { sortBy = when(sortBy) { "Name" -> "Date"; "Date" -> "Type"; "Type" -> "Size"; else -> "Name" } }) { Icon(Icons.Default.Sort, null, tint = GlassMuted) }
                        IconButton(onClick = { showHidden = !showHidden }) { Icon(Icons.Default.Visibility, null, tint = if (showHidden) GlassAccent else GlassMuted) }
                        IconButton(onClick = { previewOpen = !previewOpen }) { Icon(Icons.Default.ViewSidebar, null, tint = GlassMuted) }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) {
                        Text("Name", color = GlassMuted, modifier = Modifier.weight(1f).clickable { sortBy = "Name" })
                        Text("Type", color = GlassMuted, modifier = Modifier.width(90.dp).clickable { sortBy = "Type" })
                        Text("Date", color = GlassMuted, modifier = Modifier.width(135.dp).clickable { sortBy = "Date" })
                        Text("Size", color = GlassMuted, modifier = Modifier.width(90.dp).clickable { sortBy = "Size" })
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (gridMode) {
                            LazyVerticalGrid(GridCells.Adaptive(145.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(filtered, key = { it.path.toString() }) { item ->
                                    Column(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (item.path in selected) Color(0xFFDCEBFA) else Color(0x1AFFFFFF))
                                            .border(1.dp, GlassBorder, RoundedCornerShape(10.dp)).clickable { choose(item, ctrlHeld, shiftHeld) }.padding(12.dp)
                                    ) {
                                        Text(if (item.isDirectory) "📁" else "▤", fontSize = 26.sp, color = GlassAccent)
                                        Text(item.name, color = GlassText, maxLines = 2)
                                        Text(if (item.isDirectory) "Folder" else formatBytes(item.size), color = GlassMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                filtered.forEach { item ->
                                    GlassFileRow(item, item.path in selected, { choose(item, ctrlHeld, shiftHeld) }, { openEntry(item) }) { pos ->
                                        menu = MenuState(item, pos.x, pos.y)
                                    }
                                }
                            }
                        }
                        if (filtered.isEmpty() && !busy) Text("This folder is empty", color = GlassMuted, modifier = Modifier.align(Alignment.Center))
                        if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center), color = GlassAccent)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(status, color = GlassMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { dialog = "new-folder"; dialogValue = "" }) { Text("+ Folder", color = GlassAccent) }
                        TextButton(onClick = { dialog = "new-file"; dialogValue = "" }) { Text("+ File", color = GlassAccent) }
                        TextButton(onClick = { dialog = "zip"; dialogValue = "Archive.zip" }) { Text("ZIP", color = GlassAccent) }
                        TextButton(onClick = { if (zipArchive != null) perform("extract", FileEntry(zipArchive!!, zipArchive!!.fileName.toString(), false, 0, 0, false, false, "zip")) else perform("extract") }) { Text("Extract", color = GlassAccent) }
                        if (selected.size == 1 && selected.first().fileName.toString().endsWith(".apk", true)) {
                            TextButton(onClick = { perform("install-apk") }) { Text("Install APK via ADB", color = GlassAccent) }
                        }
                    }
                    if (busy && progress > 0) LinearProgressIndicator(progress / 100f, Modifier.fillMaxWidth(), color = GlassAccent)
                }

                if (previewWidth > 0.dp) {
                    GlassSurface(Modifier.width(previewWidth).fillMaxHeight()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Details & Preview", color = GlassText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            IconButton(onClick = { previewOpen = false }) { Icon(Icons.Default.ChevronRight, null, tint = GlassMuted) }
                        }
                        val item = entries.firstOrNull { it.path in selected }
                        if (item == null) Text("Select a file to see details.", color = GlassMuted)
                        else {
                            Text(item.name, color = GlassText, fontWeight = FontWeight.Medium)
                            Text(if (item.isDirectory) "Folder" else item.extension.uppercase().ifBlank { "File" }, color = GlassMuted, fontSize = 12.sp)
                            Text(if (item.isDirectory) "—" else formatBytes(item.size), color = GlassMuted, fontSize = 12.sp)
                            Text(DateFormat.getDateTimeInstance().format(Date(item.modifiedMillis)), color = GlassMuted, fontSize = 11.sp)
                            previewImage?.let { Image(it, null, Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(8.dp))) }
                            previewText?.let { Text(it, color = GlassText, fontSize = 11.sp, modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) }
                        }
                    }
                } else {
                    IconButton(onClick = { previewOpen = true }) { Icon(Icons.Default.ChevronLeft, null, tint = GlassText) }
                }
            }
            Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${selected.size} selected", color = GlassMuted, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text("Ctrl+C Copy   Ctrl+X Cut   Ctrl+V Paste   F2 Rename   F5 Refresh", color = GlassMuted, fontSize = 10.sp)
            }
        }

        AnimatedVisibility(
            visible = menu != null,
            enter = fadeIn() + scaleIn(initialScale = .88f, animationSpec = spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)),
            exit = fadeOut() + scaleOut(targetScale = .92f),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            menu?.let { m ->
                GlassSurface(Modifier.offset { androidx.compose.ui.unit.IntOffset(m.x.toInt().coerceAtLeast(0), m.y.toInt().coerceAtLeast(0)) }.width(190.dp)) {
                    listOf("Open" to "open", "Copy" to "copy", "Cut" to "cut", "Rename" to "rename", "Move to Recycle Bin" to "trash", "Delete permanently" to "permanent", "Extract archive" to "extract").forEach { (label, action) ->
                        Text(label, color = GlassText, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable {
                            menu = null
                            if (action == "rename") { selected = setOf(m.entry.path); dialogValue = m.entry.name; dialog = "rename" }
                            else perform(action, m.entry)
                        }.padding(9.dp))
                    }
                }
            }
        }

        if (dialog != null) {
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(when(dialog) { "rename" -> "Rename"; "new-folder" -> "Create folder"; "new-file" -> "Create file"; else -> "Create ZIP" }) },
                text = { OutlinedTextField(dialogValue, { dialogValue = it }, singleLine = true, label = { Text("Name") }) },
                confirmButton = {
                    TextButton(onClick = {
                        val action = dialog ?: return@TextButton
                        perform(action)
                    }) { Text("Continue") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
private fun TitleButton(label: String, color: Color = GlassText, onClick: () -> Unit) {
    Text(label, color = color, modifier = Modifier.padding(horizontal = 5.dp).size(32.dp).clip(RoundedCornerShape(7.dp)).clickable(onClick = onClick).wrapContentSize(), fontSize = 17.sp)
}

@Composable
private fun NavItem(name: String, subtitle: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).clickable(onClick = onClick).padding(vertical = 7.dp, horizontal = 5.dp)) {
        Text(name, color = GlassText, fontSize = 13.sp)
        Text(subtitle, color = GlassMuted, fontSize = 9.sp, maxLines = 1)
    }
}

private suspend fun <T> withContextIo(block: suspend () -> T): T = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }
