package dev.shade.charactervault

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CharacterVaultApp() }
    }
}

private data class CharacterDraft(
    val name: String = "New Character",
    val prompt: String = "",
    val dialogue: String = "",
    val sceneTitle: String = "",
    val scenePrompt: String = "",
    val initialMessage: String = ""
) {
    fun toJson() = JSONObject().apply {
        put("name", name); put("prompt", prompt); put("dialogue", dialogue)
        put("sceneTitle", sceneTitle); put("scenePrompt", scenePrompt)
        put("initialMessage", initialMessage)
    }
    companion object {
        fun fromJson(j: JSONObject) = CharacterDraft(
            j.optString("name", "New Character"), j.optString("prompt"),
            j.optString("dialogue"), j.optString("sceneTitle"),
            j.optString("scenePrompt"), j.optString("initialMessage")
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CharacterVaultApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("vault", 0) }
    var draft by remember {
        mutableStateOf(runCatching {
            val raw = prefs.getString("draft", null)
            if (raw == null) CharacterDraft() else CharacterDraft.fromJson(JSONObject(raw))
        }.getOrDefault(CharacterDraft()))
    }
    var tab by remember { mutableIntStateOf(0) }
    var savedMessage by remember { mutableStateOf("") }
    var html by remember { mutableStateOf("<h1>Hello, Character Vault</h1>\n<p>Your HTML preview appears here.</p>") }
    var css by remember { mutableStateOf("body { font-family: sans-serif; padding: 24px; }") }
    var js by remember { mutableStateOf("console.log('Preview ready');") }

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(title = {
                    Column {
                        Text("Character Vault", fontWeight = FontWeight.Bold)
                        Text("Offline-first creative workspace", style = MaterialTheme.typography.labelSmall)
                    }
                })
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = {}, label = { Text("Characters") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = {}, label = { Text("Web Studio") })
                }
            }
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                if (tab == 0) {
                    CharacterEditor(draft, { draft = it; savedMessage = "" }, {
                        prefs.edit().putString("draft", draft.toJson().toString()).apply()
                        savedMessage = "Saved on this device."
                    }, savedMessage)
                } else {
                    WebStudio(html, { html = it }, css, { css = it }, js, { js = it })
                }
            }
        }
    }
}

@Composable
private fun CharacterEditor(
    draft: CharacterDraft,
    onDraftChange: (CharacterDraft) -> Unit,
    onSave: () -> Unit,
    savedMessage: String
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Character workspace", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(draft.name, { onDraftChange(draft.copy(name = it)) },
            label = { Text("Character name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        EditorField("Character Prompt", draft.prompt, { onDraftChange(draft.copy(prompt = it)) })
        EditorField("Dialogue Examples", draft.dialogue, { onDraftChange(draft.copy(dialogue = it)) })
        EditorField("Scene Title", draft.sceneTitle, { onDraftChange(draft.copy(sceneTitle = it)) })
        EditorField("Scene Prompt", draft.scenePrompt, { onDraftChange(draft.copy(scenePrompt = it)) })
        EditorField("Initial Message", draft.initialMessage, { onDraftChange(draft.copy(initialMessage = it)) })
        Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) { Text("Save character offline") }
        if (savedMessage.isNotBlank()) Text(savedMessage, color = MaterialTheme.colorScheme.primary)
        Text("This starter saves one character draft locally. Multi-character library and export tools are planned next.",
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
private fun WebStudio(
    html: String, onHtml: (String) -> Unit,
    css: String, onCss: (String) -> Unit,
    js: String, onJs: (String) -> Unit
) {
    var preview by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Web Studio", style = MaterialTheme.typography.titleLarge)
        Text("Edit HTML, CSS and JavaScript, then preview on-device.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !preview, onClick = { preview = false }, label = { Text("Editor") })
            FilterChip(selected = preview, onClick = { preview = true }, label = { Text("Preview") })
        }
        if (!preview) {
            EditorField("index.html", html, onHtml)
            EditorField("style.css", css, onCss)
            EditorField("script.js", js, onJs)
            Button(onClick = { preview = true }, modifier = Modifier.fillMaxWidth()) { Text("Run preview") }
        } else {
            PreviewWebView(html, css, js, Modifier.fillMaxWidth().height(520.dp))
            OutlinedButton(onClick = { preview = false }, modifier = Modifier.fillMaxWidth()) { Text("Back to editor") }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PreviewWebView(html: String, css: String, js: String, modifier: Modifier = Modifier) {
    val document = remember(html, css, js) {
        """<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
        <style>$css</style></head><body>$html<script>
        try { $js } catch (e) { console.error(e); }
        </script></body></html>""".trimIndent()
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                }
            }
        },
        update = { it.loadDataWithBaseURL("https://character-vault.local/", document, "text/html", "UTF-8", null) }
    )
}
