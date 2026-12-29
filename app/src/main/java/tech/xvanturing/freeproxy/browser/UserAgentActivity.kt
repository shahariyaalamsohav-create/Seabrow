package tech.xvanturing.freeproxy.browser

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import tech.xvanturing.freeproxy.data.model.ThemeMode
import tech.xvanturing.freeproxy.ui.theme.FreeProxyTheme

class UserAgentActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UserAgentManager.init(this)
        enableEdgeToEdge()
        setContent {
            FreeProxyTheme(themeMode = ThemeMode.SYSTEM, dynamicColor = true) {
                UserAgentScreen(onBack = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserAgentScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by UserAgentManager.state.collectAsStateWithLifecycle()

    val androidAgents = remember(context) { UserAgentManager.getAndroidUserAgents(context) }
    var uaSearchQuery by remember { mutableStateOf("") }
    var showUaLibrary by remember { mutableStateOf(false) }

    var customInput by remember(state.customUserAgent) { mutableStateOf(state.customUserAgent) }
    var customMinutesInput by remember(state.intervalMinutes) { mutableStateOf(state.intervalMinutes.toString()) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(state.mode, state.nextRotateAtMs) {
        while (state.mode == UserAgentMode.RANDOMIZE) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    val remainingSec = if (state.mode == UserAgentMode.RANDOMIZE && state.nextRotateAtMs > 0L) {
        ((state.nextRotateAtMs - nowMs) / 1000L).coerceAtLeast(0L)
    } else 0L

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("User-Agent", fontWeight = FontWeight.SemiBold)
                        Text(
                            when (state.mode) {
                                UserAgentMode.DEFAULT -> "Using default profile User-Agent"
                                UserAgentMode.CUSTOM -> "Using custom User-Agent"
                                UserAgentMode.RANDOMIZE -> "Auto-randomize every ${state.intervalMinutes} min"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("ua_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
            // Mode selector
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("User-Agent Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                UserAgentMode.DEFAULT to "Default",
                                UserAgentMode.CUSTOM to "Custom",
                                UserAgentMode.RANDOMIZE to "Randomize",
                            ).forEach { (mode, label) ->
                                FilterChip(
                                    selected = state.mode == mode,
                                    onClick = { UserAgentManager.setMode(context, mode) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("ua_mode_${mode.key}"),
                                )
                            }
                        }
                    }
                }
            }

            // Randomize section
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.mode == UserAgentMode.RANDOMIZE) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                    ),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Randomize User-Agent",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "Automatically switch User-Agent on a timer",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.mode == UserAgentMode.RANDOMIZE,
                                onCheckedChange = { enabled ->
                                    UserAgentManager.setMode(
                                        context,
                                        if (enabled) UserAgentMode.RANDOMIZE else UserAgentMode.DEFAULT,
                                    )
                                },
                                modifier = Modifier.testTag("ua_randomize_switch"),
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Change UA on clear_request",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "Automatically pick a new User-Agent when Firebase sends clear_request",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.rotateOnClearRequest,
                                onCheckedChange = { enabled ->
                                    UserAgentManager.setRotateOnClearRequest(context, enabled)
                                },
                                modifier = Modifier.testTag("ua_rotate_on_clear_switch"),
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        Text("Device Pool", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                UserAgentPoolType.MOBILE to "Android (${androidAgents.size})",
                                UserAgentPoolType.DESKTOP to "Desktop (${UserAgentManager.DESKTOP_USER_AGENTS.size})",
                                UserAgentPoolType.ALL to "All (${androidAgents.size + UserAgentManager.DESKTOP_USER_AGENTS.size})",
                            ).forEach { (pool, label) ->
                                FilterChip(
                                    selected = state.poolType == pool,
                                    onClick = { UserAgentManager.setPoolType(context, pool) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("ua_pool_${pool.key}"),
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Auto-change interval (minutes)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            UserAgentManager.INTERVAL_PRESETS_MINUTES.forEach { min ->
                                FilterChip(
                                    selected = state.intervalMinutes == min,
                                    onClick = {
                                        customMinutesInput = min.toString()
                                        UserAgentManager.setIntervalMinutes(context, min)
                                        Toast.makeText(context, "UA changes every $min min", Toast.LENGTH_SHORT).show()
                                    },
                                    label = { Text("${min}m") },
                                    modifier = Modifier.testTag("ua_interval_$min"),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = customMinutesInput,
                                onValueChange = { value ->
                                    customMinutesInput = value.filter { it.isDigit() }
                                },
                                label = { Text("Custom minutes") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f).testTag("ua_custom_minutes_input"),
                            )
                            OutlinedButton(
                                onClick = {
                                    val mins = customMinutesInput.toIntOrNull()?.coerceIn(1, 1440) ?: 5
                                    customMinutesInput = mins.toString()
                                    UserAgentManager.setIntervalMinutes(context, mins)
                                    Toast.makeText(context, "Interval set to $mins minute(s)", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.testTag("ua_apply_minutes"),
                            ) {
                                Text("Set")
                            }
                        }

                        if (state.mode == UserAgentMode.RANDOMIZE) {
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    val mm = remainingSec / 60L
                                    val ss = remainingSec % 60L
                                    Text(
                                        "Next change in: %02d:%02d".format(mm, ss),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        state.activeRandomUserAgent.ifBlank { "Press Randomize Now" },
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                UserAgentManager.setMode(context, UserAgentMode.RANDOMIZE)
                                val ua = UserAgentManager.rotateNow(context, reloadWebView = true)
                                Toast.makeText(context, "User-Agent randomized!", Toast.LENGTH_SHORT).show()
                                customInput = if (state.mode == UserAgentMode.CUSTOM) customInput else ua
                            },
                            modifier = Modifier.fillMaxWidth().testTag("ua_randomize_now"),
                        ) {
                            Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Randomize Now")
                        }
                    }
                }
            }

            // Custom User-Agent section
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Custom User-Agent", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customInput,
                            onValueChange = { customInput = it },
                            label = { Text("Custom UA string") },
                            minLines = 3,
                            maxLines = 5,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth().testTag("ua_custom_input"),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                UserAgentManager.setCustomUserAgent(context, customInput)
                                UserAgentManager.setMode(context, UserAgentMode.CUSTOM)
                                Toast.makeText(context, "Custom User-Agent applied", Toast.LENGTH_SHORT).show()
                            },
                            enabled = customInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().testTag("ua_save_custom"),
                        ) {
                            Text("Save & Use Custom User-Agent")
                        }
                    }
                }
            }
            // Built-in 1000 Android User-Agents browser/picker
            item {
                val filteredAgents = remember(androidAgents, uaSearchQuery) {
                    val q = uaSearchQuery.trim()
                    if (q.isEmpty()) androidAgents else androidAgents.filter { it.contains(q, ignoreCase = true) }
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Android User-Agent Library (${androidAgents.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "Showing ${minOf(filteredAgents.size, 25)} of ${filteredAgents.size} matches",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = { showUaLibrary = !showUaLibrary },
                                modifier = Modifier.testTag("ua_toggle_library"),
                            ) {
                                Text(if (showUaLibrary) "Hide" else "Browse")
                            }
                        }

                        if (showUaLibrary) {
                            OutlinedTextField(
                                value = uaSearchQuery,
                                onValueChange = { uaSearchQuery = it },
                                label = { Text("Search device, Android version, or browser") },
                                placeholder = { Text("e.g. Pixel 9, SM-S938B, Firefox, Android 15") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("ua_library_search"),
                            )
                            filteredAgents.take(25).forEach { ua ->
                                Surface(
                                    onClick = {
                                        customInput = ua
                                        UserAgentManager.setCustomUserAgent(context, ua)
                                        UserAgentManager.setMode(context, UserAgentMode.CUSTOM)
                                        Toast.makeText(context, "Android User-Agent applied", Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        ua,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
