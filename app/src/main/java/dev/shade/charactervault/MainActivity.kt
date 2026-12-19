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
    var tab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("Saved locally on this device.") }
    var previewOpen by remember { mutableStateOf(false) }
    var pendingJson by remember { mutableStateOf("") }
    var pendingZip by remember { mutableStateOf<ByteArray?>(null) }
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
        save(library + item); selectedId = item.id
    }

    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Column {
                Text("Character Vault", fontWeight = FontWeight.Bold)
                Text("Offline-first creative workspace", style = MaterialTheme.typography.labelSmall)
            } }) },
            bottomBar = { NavigationBar {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Text("✦") }, label = { Text("Characters") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Text("</>") }, label = { Text("Web Studio") })
            } }
        ) { padding ->
            if (tab == 1) WebStudio(html, { html = it }, css, { css = it }, js, { js = it }, Modifier.padding(padding))
            else Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Character library", style = MaterialTheme.typography.titleLarge)
                        Text("${library.size} saved profile(s)", style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { create() }) { Icon(Icons.Default.Add, null); Text(" New") }
                }
                OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Search characters") }, singleLine = true)
                library.filter { it.name.contains(search, true) || it.prompt.contains(search, true) }.forEach { item ->
                    Card(Modifier.fillMaxWidth().clickable { selectedId = item.id },
                        colors = CardDefaults.cardColors(containerColor =
                            if (item.id == selectedId) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(14.dp)) {
                            Text(item.name.ifBlank { "Untitled Character" }, fontWeight = FontWeight.SemiBold)
                            Text(item.prompt.takeIf { it.isNotBlank() }?.take(90) ?: "Prompt not written yet",
                                style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        pendingJson = selected?.let { libraryJson(listOf(it)) } ?: libraryJson(library)
                        jsonSaver.launch("character-vault.json")
                    }, modifier = Modifier.weight(1f)) { Text("Export JSON") }
                    OutlinedButton(onClick = {
                        pendingZip = zipBackup(library)
                        zipSaver.launch("character-vault-backup.zip")
                    }, modifier = Modifier.weight(1f)) { Text("Backup ZIP") }
                }
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "application/zip", "application/octet-stream", "*/*")) },
                    modifier = Modifier.fillMaxWidth()) { Text("Import JSON / Restore ZIP") }

                if (selected != null) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Character editor", style = MaterialTheme.typography.titleLarge)
                        Row {
                            IconButton(onClick = {
                                val copy = selected.copy(id = UUID.randomUUID().toString(), name = selected.name + " (Copy)")
                                save(library + copy); selectedId = copy.id
                            }) { Icon(Icons.Default.ContentCopy, "Duplicate") }
                            IconButton(onClick = {
                                if (library.size > 1) {
                                    val rest = library.filterNot { it.id == selected.id }
                                    save(rest); selectedId = rest.first().id
                                } else {
                                    val fresh = CharacterDraft()
                                    save(listOf(fresh)); selectedId = fresh.id
                                }
                            }) { Icon(Icons.Default.Delete, "Delete") }
                        }
                    }
                    CharacterEditor(selected, { edit(it) })
                    Button(onClick = { previewOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Preview character")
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
                            type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "Character Vault - ${selected.name}")
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share character text"))
                    }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Share, null); Text(" Share character text") }
                }
                Text(notice, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                Text("Import adds profiles to your current library; it does not overwrite existing characters.",
                    style = MaterialTheme.typography.bodySmall)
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
