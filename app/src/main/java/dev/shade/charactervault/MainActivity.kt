package dev.shade.charactervault

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CharacterVaultApp() }
    }
}

private data class CharacterDraft(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "New Character",
    val prompt: String = "",
    val dialogue: String = "",
    val sceneTitle: String = "",
    val scenePrompt: String = "",
    val initialMessage: String = ""
) {
    fun json() = JSONObject().apply {
        put("id", id); put("name", name); put("prompt", prompt)
        put("dialogue", dialogue); put("sceneTitle", sceneTitle)
        put("scenePrompt", scenePrompt); put("initialMessage", initialMessage)
    }
    companion object {
        fun parse(j: JSONObject) = CharacterDraft(
            id = j.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = j.optString("name", "New Character"),
            prompt = j.optString("prompt"), dialogue = j.optString("dialogue"),
            sceneTitle = j.optString("sceneTitle"), scenePrompt = j.optString("scenePrompt"),
            initialMessage = j.optString("initialMessage")
        )
    }
}

private fun libraryJson(items: List<CharacterDraft>) =
    JSONObject().put("format", "CharacterVault").put("version", 1)
        .put("characters", JSONArray().apply { items.forEach { put(it.json()) } }).toString(2)

private fun parseCharacters(raw: String): List<CharacterDraft> {
    val root = JSONObject(raw)
    val array = if (root.has("characters")) root.getJSONArray("characters") else JSONArray().put(root)
    return List(array.length()) { CharacterDraft.parse(array.getJSONObject(it)) }
}

private fun loadLibrary(p: android.content.SharedPreferences): List<CharacterDraft> = runCatching {
    val raw = p.getString("characters", null)
    if (raw != null) {
        val a = JSONArray(raw)
        List(a.length()) { CharacterDraft.parse(a.getJSONObject(it)) }
    } else {
        val old = p.getString("draft", null)
        listOf(if (old == null) CharacterDraft() else CharacterDraft.parse(JSONObject(old)))
    }
}.getOrDefault(listOf(CharacterDraft()))

private fun zipBackup(items: List<CharacterDraft>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        zip.putNextEntry(ZipEntry("characters.json"))
        zip.write(libraryJson(items).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        zip.putNextEntry(ZipEntry("README.txt"))
        zip.write("Character Vault backup. Import this ZIP in Character Vault to restore the library.".toByteArray())
        zip.closeEntry()
    }
    return output.toByteArray()
}

private fun readBackup(bytes: ByteArray): List<CharacterDraft> {
    val zip = ZipInputStream(ByteArrayInputStream(bytes))
    zip.use { input ->
        while (true) {
            val entry = input.nextEntry ?: break
            if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                val content = input.readBytes().toString(Charsets.UTF_8)
                return parseCharacters(content)
            }
        }
    }
    return parseCharacters(bytes.toString(Charsets.UTF_8))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CharacterVaultApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("vault", 0) }
    var library by remember { mutableStateOf(loadLibrary(prefs)) }
    var selectedId by remember { mutableStateOf(library.first().id) }
    var screen by remember { mutableStateOf("library") }
    var search by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("Everything is saved on this device.") }
    var previewOpen by remember { mutableStateOf(false) }
    var pendingJson by remember { mutableStateOf("") }
    var pendingZip by remember { mutableStateOf<ByteArray?>(null) }
    var darkTheme by remember { mutableStateOf(prefs.getBoolean("darkTheme", true)) }
    var gridView by remember { mutableStateOf(prefs.getBoolean("gridView", true)) }
    var html by remember { mutableStateOf("<h1>Hello, Character Vault</h1><p>Preview</p>") }
    var css by remember { mutableStateOf("body { font-family: sans-serif; padding: 24px; }") }
    var js by remember { mutableStateOf("console.log('Preview ready');") }

    val jsonSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(pendingJson.toByteArray()) }
        }.onSuccess { notice = "JSON file exported." }.onFailure { notice = "Export failed: ${it.message}" }
    }
    val zipSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(pendingZip ?: byteArrayOf()) }
        }.onSuccess { notice = "ZIP backup created." }.onFailure { notice = "Backup failed: ${it.message}" }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open the selected file.")
            val imported = readBackup(bytes)
            require(imported.isNotEmpty()) { "No character profiles were found in that file." }
            val merged = library.toMutableList()
            imported.forEach { incoming ->
                val unique = if (merged.any { it.id == incoming.id }) incoming.copy(id = UUID.randomUUID().toString()) else incoming
                merged.add(unique)
            }
            merged
        }.onSuccess { restored ->
            library = restored
            prefs.edit().putString("characters", JSONArray().apply { restored.forEach { put(it.json()) } }.toString()).apply()
            selectedId = restored.last().id
            notice = "Imported successfully. Existing profiles were kept."
        }.onFailure { notice = "Import failed: ${it.message}" }
    }

    val selected = library.firstOrNull { it.id == selectedId }
    fun save(items: List<CharacterDraft>) {
        library = items
        prefs.edit().putString("characters", JSONArray().apply { items.forEach { put(it.json()) } }.toString()).apply()
        notice = "Saved locally on this device."
    }
    fun edit(item: CharacterDraft) = save(library.map { if (it.id == item.id) item else it })
    fun create() {
        val item = CharacterDraft(name = "New Character ${library.size + 1}")
        save(library + item)
        selectedId = item.id
        screen = "editor"
    }
    fun exportSelected() {
        pendingJson = selected?.let { libraryJson(listOf(it)) } ?: libraryJson(library)
        jsonSaver.launch("character-vault.json")
    }
    fun backupLibrary() {
        pendingZip = zipBackup(library)
        zipSaver.launch("character-vault-backup.zip")
    }

    val palette = if (darkTheme) darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF78B9FF),
        onPrimary = androidx.compose.ui.graphics.Color(0xFF06213B),
        secondary = androidx.compose.ui.graphics.Color(0xFF9BCBFF),
        background = androidx.compose.ui.graphics.Color(0xFF0A1220),
        surface = androidx.compose.ui.graphics.Color(0xFF111D2D),
        surfaceVariant = androidx.compose.ui.graphics.Color(0xFF1A2A40),
        onSurface = androidx.compose.ui.graphics.Color(0xFFE6F0FF),
        onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFB2C4DA)
    ) else lightColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF1769AA),
        onPrimary = androidx.compose.ui.graphics.Color.White,
        secondary = androidx.compose.ui.graphics.Color(0xFF347FBF),
        background = androidx.compose.ui.graphics.Color(0xFFF4F8FD),
        surface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
        surfaceVariant = androidx.compose.ui.graphics.Color(0xFFE7F0FA),
        onSurface = androidx.compose.ui.graphics.Color(0xFF17283B),
        onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF52677E)
    )

    MaterialTheme(colorScheme = palette) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        if (screen == "editor") {
                            IconButton(onClick = { screen = "library" }) {
                                Text("‹", style = MaterialTheme.typography.headlineMedium)
                            }
                        } else {
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                                Text("CV", Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    },
                    title = {
                        Column {
                            Text(when (screen) {
                                "editor" -> "Character editor"
                                "studio" -> "Web Studio"
                                "settings" -> "Vault settings"
                                else -> "Character Vault"
                            }, fontWeight = FontWeight.Bold)
                            Text("Your offline creative workspace", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            darkTheme = !darkTheme
                            prefs.edit().putBoolean("darkTheme", darkTheme).apply()
                        }) { Text(if (darkTheme) "☀" else "☾", style = MaterialTheme.typography.titleLarge) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                )
            },
            bottomBar = {
                if (screen != "editor") NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(selected = screen == "library", onClick = { screen = "library" },
                        icon = { Text("▦") }, label = { Text("Library") })
                    NavigationBarItem(selected = screen == "studio", onClick = { screen = "studio" },
                        icon = { Text("</>") }, label = { Text("Studio") })
                    NavigationBarItem(selected = screen == "settings", onClick = { screen = "settings" },
                        icon = { Text("⚙") }, label = { Text("Settings") })
                }
            }
        ) { padding ->
            when (screen) {
                "studio" -> WebStudio(html, { html = it }, css, { css = it }, js, { js = it }, Modifier.padding(padding))
                "settings" -> Column(
                    Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("Your workspace", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Keep your character library portable and safe.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Library backup", fontWeight = FontWeight.Bold)
                            Text("${library.size} character profile(s)", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = { backupLibrary() }, Modifier.fillMaxWidth()) { Text("Create ZIP backup") }
                            OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "application/zip", "application/octet-stream", "*/*")) },
                                Modifier.fillMaxWidth()) { Text("Import JSON / Restore ZIP") }
                            OutlinedButton(onClick = { exportSelected() }, Modifier.fillMaxWidth()) { Text("Export selected as JSON") }
                        }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Appearance", fontWeight = FontWeight.Bold)
                            Text(if (darkTheme) "Dark theme is enabled" else "Light theme is enabled",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            OutlinedButton(onClick = {
                                darkTheme = !darkTheme
                                prefs.edit().putBoolean("darkTheme", darkTheme).apply()
                            }, Modifier.fillMaxWidth()) { Text("Switch to ${if (darkTheme) "light" else "dark"} theme") }
                        }
                    }
                    Text(notice, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                "editor" -> if (selected != null) Column(
                    Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("PROFILE WORKSPACE", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(selected.name, { edit(selected.copy(name = it)) },
                        label = { Text("Character name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    CharacterEditor(selected, { edit(it) })
                    Button(onClick = { previewOpen = true }, Modifier.fillMaxWidth()) { Text("Preview character") }
                    OutlinedButton(onClick = { exportSelected() }, Modifier.fillMaxWidth()) { Text("Export this character") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val copy = selected.copy(id = UUID.randomUUID().toString(), name = selected.name + " (Copy)")
                            save(library + copy); selectedId = copy.id
                        }, Modifier.weight(1f)) { Text("Duplicate") }
                        OutlinedButton(onClick = {
                            if (library.size > 1) {
                                val rest = library.filterNot { it.id == selected.id }
                                save(rest); selectedId = rest.first().id; screen = "library"
                            } else {
                                val fresh = CharacterDraft()
                                save(listOf(fresh)); selectedId = fresh.id
                            }
                        }, Modifier.weight(1f)) { Text("Delete") }
                    }
                    OutlinedButton(onClick = {
                        val text = """Character: ${selected.name}

=== Character Prompt ===
${selected.prompt}

=== Dialogue Examples ===
${selected.dialogue}

=== Scene Title ===
${selected.sceneTitle}

=== Scene Prompt ===
${selected.scenePrompt}

=== Initial Message ===
${selected.initialMessage}"""
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Character Vault - ${selected.name}")
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share character text"))
                    }, Modifier.fillMaxWidth()) { Text("Share character text") }
                    Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                } else {
                    Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Text("Choose a character from your library.")
                    }
                }
                else -> Column(
                    Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Your characters", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("${library.size} saved profile(s) · stored locally",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(onClick = { create() }, Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Create a character")
                    }
                    OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search your characters") }, leadingIcon = { Text("⌕") }, singleLine = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("LIBRARY", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = gridView, onClick = {
                                gridView = true; prefs.edit().putBoolean("gridView", true).apply()
                            }, label = { Text("Grid") })
                            FilterChip(selected = !gridView, onClick = {
                                gridView = false; prefs.edit().putBoolean("gridView", false).apply()
                            }, label = { Text("List") })
                        }
                    }
                    val filtered = library.filter { it.name.contains(search, true) || it.prompt.contains(search, true) }
                    if (filtered.isEmpty()) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("✦", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
                                Text("No characters found", fontWeight = FontWeight.Bold)
                                Text("Try another search or create a new character.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else if (gridView) {
                        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
                            modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            userScrollEnabled = false
                        ) {
                            items(filtered.size) { index ->
                                val item = filtered[index]
                                CharacterLibraryCard(item, item.id == selectedId, true) {
                                    selectedId = item.id; screen = "editor"
                                }
                            }
                        }
                    } else {
                        filtered.forEach { item ->
                            CharacterLibraryCard(item, item.id == selectedId, false) {
                                selectedId = item.id; screen = "editor"
                            }
                        }
                    }
                    Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    if (previewOpen && selected != null) {
        AlertDialog(
            onDismissRequest = { previewOpen = false },
            title = { Text(selected.name.ifBlank { "Character Preview" }) },
            text = {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PreviewSection("Character Prompt", selected.prompt)
                    PreviewSection("Dialogue Examples", selected.dialogue)
                    PreviewSection("Scene Title", selected.sceneTitle)
                    PreviewSection("Scene Prompt", selected.scenePrompt)
                    PreviewSection("Initial Message", selected.initialMessage)
                }
            },
            confirmButton = { TextButton(onClick = { previewOpen = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun CharacterLibraryCard(item: CharacterDraft, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    val filled = listOf(item.prompt, item.dialogue, item.sceneTitle, item.scenePrompt, item.initialMessage).count { it.isNotBlank() }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        ),
        border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Column(Modifier.padding(if (compact) 13.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium
            ) {
                Box(Modifier.fillMaxWidth().height(if (compact) 76.dp else 54.dp),
                    contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text("✦", style = MaterialTheme.typography.headlineLarge,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary)
                }
            }
            Text(item.name.ifBlank { "Untitled Character" }, fontWeight = FontWeight.Bold,
                maxLines = 1, style = MaterialTheme.typography.titleMedium)
            Text(item.prompt.takeIf { it.isNotBlank() }?.take(72) ?: "A new story waiting to be written.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${filled} / 5 sections", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
                Text("Edit  ›", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun PreviewSection(title: String, content: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold)
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
            Text(content.ifBlank { "(Empty)" }, Modifier.fillMaxWidth().padding(10.dp))
        }
    }
}

@Composable
private fun CharacterEditor(d: CharacterDraft, change: (CharacterDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(d.name, { change(d.copy(name = it)) }, label = { Text("Character name") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        EditorField("Character Prompt", d.prompt) { change(d.copy(prompt = it)) }
        EditorField("Dialogue Examples", d.dialogue) { change(d.copy(dialogue = it)) }
        EditorField("Scene Title", d.sceneTitle) { change(d.copy(sceneTitle = it)) }
        EditorField("Scene Prompt", d.scenePrompt) { change(d.copy(scenePrompt = it)) }
        EditorField("Initial Message", d.initialMessage) { change(d.copy(initialMessage = it)) }
        Text("Saved automatically on this device.", color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun EditorField(title: String, value: String, onValue: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(value, onValue, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            minLines = 4, placeholder = { Text("Write $title here…") })
    }
}

@Composable
private fun WebStudio(html: String, onHtml: (String) -> Unit, css: String, onCss: (String) -> Unit,
    js: String, onJs: (String) -> Unit, modifier: Modifier = Modifier) {
    var preview by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Web Studio", style = MaterialTheme.typography.titleLarge)
        Text("Edit HTML, CSS and JavaScript, then preview on-device.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !preview, onClick = { preview = false }, label = { Text("Editor") })
            FilterChip(selected = preview, onClick = { preview = true }, label = { Text("Preview") })
        }
        if (!preview) {
            EditorField("index.html", html, onHtml); EditorField("style.css", css, onCss)
            EditorField("script.js", js, onJs)
            Button(onClick = { preview = true }, Modifier.fillMaxWidth()) { Text("Run preview") }
        } else {
            PreviewWebView(html, css, js, Modifier.fillMaxWidth().height(520.dp))
            OutlinedButton(onClick = { preview = false }, Modifier.fillMaxWidth()) { Text("Back to editor") }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PreviewWebView(html: String, css: String, js: String, modifier: Modifier = Modifier) {
    val document = remember(html, css, js) {
        """<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><style>$css</style></head><body>$html<script>try { $js } catch (e) { console.error(e); }</script></body></html>"""
    }
    AndroidView(modifier = modifier, factory = { ctx ->
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = true
            }
        }
    }, update = { it.loadDataWithBaseURL("https://character-vault.local/", document, "text/html", "UTF-8", null) })
}
