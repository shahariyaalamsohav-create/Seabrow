package tech.xvanturing.freeproxy.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import tech.xvanturing.freeproxy.data.model.ThemeMode
import tech.xvanturing.freeproxy.ui.theme.FreeProxyTheme

class CookieManagerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialUrl = intent?.getStringExtra(EXTRA_URL)
        enableEdgeToEdge()
        setContent {
            FreeProxyTheme(themeMode = ThemeMode.SYSTEM, dynamicColor = true) {
                CookieManagerScreen(
                    initialUrl = initialUrl,
                    onBack = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_URL = "extra_cookie_url"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CookieManagerScreen(
    initialUrl: String? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val defaultUrl = remember(initialUrl) {
        val candidate = initialUrl?.takeIf { it.isNotBlank() && it != "about:blank" }
            ?: BrowserRuntimeBridge.getActiveUrl(context)
        BrowserRuntimeBridge.normalizeUrl(candidate)
    }

    var targetUrl by remember { mutableStateOf(defaultUrl) }
    var snapshot by remember { mutableStateOf(BrowserRuntimeBridge.readCookiesForUrls(listOf(defaultUrl))) }
    var showRaw by remember { mutableStateOf(true) }
    var confirmClearAll by remember { mutableStateOf(false) }

    fun refresh(url: String = targetUrl) {
        val norm = BrowserRuntimeBridge.normalizeUrl(url)
        snapshot = BrowserRuntimeBridge.readCookiesForUrls(listOf(norm))
    }

    LaunchedEffect(Unit) { refresh(defaultUrl) }

    fun copyText(label: String, text: String) {
        if (text.isBlank()) {
            Toast.makeText(context, "No cookies to copy", Toast.LENGTH_SHORT).show()
            return
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "Copied $label", Toast.LENGTH_SHORT).show()
    }

    fun buildJsonCookies(): String {
        val arr = JSONArray()
        snapshot.cookies.forEach { c ->
            arr.put(
                JSONObject()
                    .put("name", c.name)
                    .put("value", c.value)
                    .put("domain", c.domain),
            )
        }
        return arr.toString(2)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Cookie Manager", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${snapshot.cookies.size} cookie(s) · HttpOnly included",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("cookies_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { refresh() }, modifier = Modifier.testTag("cookies_refresh")) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh cookies")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedTextField(
                    value = targetUrl,
                    onValueChange = { targetUrl = it },
                    label = { Text("Website URL") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { refresh(targetUrl) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Load cookies")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("cookies_url_input"),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val quickDomains = listOf(
                        "Current" to BrowserRuntimeBridge.getActiveUrl(context),
                        "m.facebook.com" to "https://m.facebook.com",
                        "www.facebook.com" to "https://www.facebook.com",
                        "facebook.com" to "https://facebook.com",
                    )
                    quickDomains.forEach { (label, url) ->
                        AssistChip(
                            onClick = {
                                targetUrl = url
                                refresh(url)
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { copyText("cookies", snapshot.rawCookieHeader) },
                        enabled = snapshot.rawCookieHeader.isNotBlank(),
                        modifier = Modifier.weight(1f).testTag("cookies_copy_raw"),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Cookie")
                    }
                    OutlinedButton(
                        onClick = { copyText("cookies JSON", buildJsonCookies()) },
                        enabled = snapshot.cookies.isNotEmpty(),
                        modifier = Modifier.weight(1f).testTag("cookies_copy_json"),
                    ) {
                        Text("Copy JSON")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            BrowserRuntimeBridge.deleteCookiesForUrl(targetUrl) {
                                Toast.makeText(context, "Deleted cookies for ${BrowserRuntimeBridge.extractHost(targetUrl)}", Toast.LENGTH_SHORT).show()
                                refresh(targetUrl)
                            }
                        },
                        enabled = snapshot.cookies.isNotEmpty(),
                        modifier = Modifier.weight(1f).testTag("cookies_delete_domain"),
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete Domain")
                    }
                    Button(
                        onClick = { confirmClearAll = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.weight(1f).testTag("cookies_delete_all"),
                    ) {
                        Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete All")
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        BrowserSignalHandler.pushCookiesNow(context, targetUrl) { ok, count ->
                            if (!ok) {
                                Toast.makeText(context, "Firebase not ready or write failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("cookies_push_firebase"),
                ) {
                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Push Cookies to Firebase (cookie_result & cookie_list)")
                }
            }

            if (snapshot.rawCookieHeader.isNotBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Raw Cookie String", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { showRaw = !showRaw }) {
                                    Text(if (showRaw) "Hide" else "View")
                                }
                            }
                            if (snapshot.cUser.isNotBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.padding(bottom = 8.dp),
                                ) {
                                    Text(
                                        "c_user: ${snapshot.cUser}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            if (showRaw) {
                                Text(
                                    snapshot.rawCookieHeader,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (snapshot.cookies.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp).fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("No cookies found", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Open the website in the browser and refresh here to inspect cookies.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(snapshot.cookies, key = { "${it.domain}_${it.name}" }) { cookie ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    cookie.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    cookie.value,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { copyText(cookie.name, "${cookie.name}=${cookie.value}") }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy ${cookie.name}")
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Delete ALL cookies & site data?") },
            text = { Text("This clears all WebView cookies (including HttpOnly), localStorage, IndexedDB, history, and cache.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearAll = false
                        BrowserRuntimeBridge.executeClearAllData {
                            Toast.makeText(context, "All cookies & site data cleared", Toast.LENGTH_SHORT).show()
                            refresh(targetUrl)
                        }
                    },
                ) {
                    Text("Delete All", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("Cancel") }
            },
        )
    }
}
