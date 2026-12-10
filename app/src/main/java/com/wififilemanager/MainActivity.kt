package com.wififilemanager

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestStoragePermissions()

        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    HomeScreen(activity = this)
                }
            }
        }
    }

    private fun requestStoragePermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            perms += Manifest.permission.POST_NOTIFICATIONS
            perms += Manifest.permission.READ_MEDIA_IMAGES
            perms += Manifest.permission.READ_MEDIA_VIDEO
            perms += Manifest.permission.READ_MEDIA_AUDIO
        } else {
            perms += Manifest.permission.READ_EXTERNAL_STORAGE
            perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
        }
        val toRequest = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (toRequest.isNotEmpty()) permLauncher.launch(toRequest.toTypedArray())

        // Request MANAGE_EXTERNAL_STORAGE for full file manager access on Android 11+
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                intent.data = Uri.parse("package:$packageName")
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(activity: MainActivity) {
    var deviceName by remember { mutableStateOf(ServerPrefs.getDeviceName(activity)) }
    var allowUpload by remember { mutableStateOf(ServerPrefs.getAllowUpload(activity)) }
    var allowDelete by remember { mutableStateOf(ServerPrefs.getAllowDelete(activity)) }
    var allowRename by remember { mutableStateOf(ServerPrefs.getAllowRename(activity)) }
    var allowZip by remember { mutableStateOf(ServerPrefs.getAllowZip(activity)) }
    var isRunning by remember { mutableStateOf(ServerService.isRunning) }
    var serverIp by remember { mutableStateOf(ServerService.serverIp ?: "-") }
    var showDeveloper by remember { mutableStateOf(false) }
    val port = ServerService.PORT

    LaunchedEffect(isRunning) {
        if (!isRunning) {
            serverIp = "-"
        } else {
            var attempts = 0
            while (isRunning && !ServerService.isRunning && attempts < 20) {
                delay(250)
                attempts++
            }
            if (ServerService.isRunning) {
                while (isRunning && ServerService.isRunning) {
                    serverIp = ServerService.serverIp ?: "-"
                    delay(500)
                }
            }
            if (isRunning && !ServerService.isRunning) {
                isRunning = false
                serverIp = "-"
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "📶 WiFi File Manager",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = { showDeveloper = true },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text("About App Developer", style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Share this phone's storage over WiFi.",
            style = MaterialTheme.typography.bodySmall)

        Spacer(Modifier.height(16.dp))
        OutlinedCard {
            Column(Modifier.padding(16.dp)) {
                Text("Server", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("Status: " + if (isRunning) "Running ✔" else "Stopped")
                Text("IP: http://$serverIp:$port")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (isRunning) {
                                val i = Intent(activity, ServerService::class.java)
                                activity.stopService(i)
                                isRunning = false
                            } else {
                                val i = Intent(activity, ServerService::class.java)
                                ContextCompat.startForegroundService(activity, i)
                                isRunning = true
                            }
                        }
                    ) { Text(if (isRunning) "Stop Server" else "Start Server") }

                    OutlinedButton(onClick = {
                        val intent = Intent(activity, ServerService::class.java)
                        activity.stopService(intent)
                        isRunning = false
                        ServerService.serverIp = null
                        serverIp = "-"
                    }) { Text("Reset") }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Open http://$serverIp:$port on another device on the same WiFi.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        OutlinedCard {
            Column(Modifier.padding(16.dp)) {
                Text("Host settings", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = deviceName,
                    onValueChange = {
                        deviceName = it
                        ServerPrefs.setDeviceName(activity, it)
                    },
                    label = { Text("Device name (shown to visitors)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))
                SwitchRow("Allow visitors to upload files", allowUpload) {
                    allowUpload = it; ServerPrefs.setAllowUpload(activity, it)
                }
                SwitchRow("Allow visitors to delete files", allowDelete) {
                    allowDelete = it; ServerPrefs.setAllowDelete(activity, it)
                }
                SwitchRow("Allow visitors to rename files", allowRename) {
                    allowRename = it; ServerPrefs.setAllowRename(activity, it)
                }
                SwitchRow("Allow visitors to create ZIPs", allowZip) {
                    allowZip = it; ServerPrefs.setAllowZip(activity, it)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        OutlinedCard {
            Column(Modifier.padding(16.dp)) {
                Text("Storage roots shared", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("• Internal: ${Environment.getExternalStorageDirectory().absolutePath}")
                val sd = System.getenv("EXTERNAL_STORAGE2")
                    ?: "/storage/sdcard1"
                Text("• SD card: $sd (if mounted)")
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    try { activity.startActivity(intent) } catch (_: Exception) {}
                }) { Text("Grant all-files access") }
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showDeveloper) {
        AlertDialog(
            onDismissRequest = { showDeveloper = false },
            title = {
                Text(
                    "ABOUT DEVELOPER",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.developer_profile),
                        contentDescription = "Developer profile photo",
                        modifier = Modifier
                            .size(176.dp)
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Ikhlaq Mughal",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        "Android & Web Developer",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "I am a software developer with 3 years of experience in Android app development and 5 years in web development. I enjoy turning ideas into reliable, user-friendly digital experiences and continuously learning new technologies.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(14.dp))
                    DeveloperInfoRow("Phone", "03027203395")
                    DeveloperInfoRow("WhatsApp", "03019247594")
                    DeveloperInfoRow("Email", "samundrilinks@gmail.com")
                    DeveloperInfoRow("Location", "Samundri City, Pakistan")
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "“Dream Big, Code Better, Build Something Great.”",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showDeveloper = false }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
fun DeveloperInfoRow(label: String, value: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Text(
            "$label:  $value",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
