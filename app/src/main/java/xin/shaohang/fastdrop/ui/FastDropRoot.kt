package xin.shaohang.fastdrop.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xin.shaohang.fastdrop.R
import xin.shaohang.fastdrop.core.LinkTransport
import xin.shaohang.fastdrop.core.TransferPhase
import xin.shaohang.fastdrop.core.TransferRole
import xin.shaohang.fastdrop.core.formatBytes
import xin.shaohang.fastdrop.core.formatSpeed
import xin.shaohang.fastdrop.data.DisplayNameStore
import xin.shaohang.fastdrop.data.HistoryDirection
import xin.shaohang.fastdrop.data.HistoryRecord
import xin.shaohang.fastdrop.data.HistoryStatus
import xin.shaohang.fastdrop.data.ReceivedFolder
import xin.shaohang.fastdrop.net.NearbyDevice
import xin.shaohang.fastdrop.net.NearbySource
import xin.shaohang.fastdrop.net.RadioHelper
import xin.shaohang.fastdrop.permission.AppPermissions
import xin.shaohang.fastdrop.session.AppScreen
import xin.shaohang.fastdrop.session.SessionUiState
import xin.shaohang.fastdrop.session.TransferCoordinator
import xin.shaohang.fastdrop.ui.scanner.QrScanner
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FastDropRoot(coordinator: TransferCoordinator) {
    val state by coordinator.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingRole by remember { mutableStateOf<TransferRole?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val denied = result.filterValues { !it }.keys.toList()
        val granted = denied.isEmpty()
        coordinator.onPermissionsResult(granted, denied)
        pendingRole = null
    }

    val wifiPanelLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        coordinator.onRadioSettingsReturned()
    }

    val bluetoothEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        coordinator.onRadioSettingsReturned()
    }

    val appSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val role = state.role ?: pendingRole
        val perms = if (role == TransferRole.RECEIVE) {
            AppPermissions.receivePermissions()
        } else {
            AppPermissions.sendPermissions()
        }
        if (AppPermissions.hasAll(context, perms)) {
            coordinator.onPermissionsResult(true)
        } else {
            coordinator.onPermissionsResult(false, AppPermissions.missing(context, perms))
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        uris.forEach { uri ->
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: Exception) {
            }
        }
        coordinator.onFilesPicked(uris)
    }

    LaunchedEffect(state.phase, state.role) {
        if (state.phase == TransferPhase.PICKING_FILES) {
            picker.launch(arrayOf("*/*"))
        }
    }

    LaunchedEffect(Unit) {
        coordinator.refreshVpn()
    }

    when (state.screen) {
        AppScreen.HOME -> HomeScreen(
            vpnActive = state.vpnActive,
            displayName = state.displayName.ifBlank { coordinator.displayName() },
            onSaveDisplayName = { coordinator.saveDisplayName(it) },
            onSend = {
                pendingRole = TransferRole.SEND
                coordinator.beginSend()
            },
            onReceive = {
                pendingRole = TransferRole.RECEIVE
                coordinator.beginReceive()
            },
            onHistory = { coordinator.openHistory() },
            onOpenReceivedFolder = { openReceivedFolder(context) },
        )
        AppScreen.HISTORY -> HistoryScreen(
            records = coordinator.history(),
            onBack = { coordinator.backHome() },
            onOpen = { record -> openHistoryRecord(context, record) },
            onOpenReceivedFolder = { openReceivedFolder(context) },
        )
        AppScreen.SESSION -> SessionScreen(
            state = state,
            onCancel = { coordinator.cancel() },
            onDone = { coordinator.backHome() },
            onQr = { coordinator.onQrText(it) },
            onNearby = { coordinator.onNearbySelected(it) },
            onSwitchHotspot = { coordinator.switchToHotspotChannel() },
            onOpenWifiPanel = {
                wifiPanelLauncher.launch(RadioHelper.wifiSettingsIntent())
            },
            onEnableBluetooth = {
                bluetoothEnableLauncher.launch(RadioHelper.bluetoothEnableIntent())
            },
            onOpenAppSettings = {
                appSettingsLauncher.launch(AppPermissions.appDetailsSettingsIntent(context))
            },
            onOpenReceivedFolder = { openReceivedFolder(context) },
            onRequestPermissions = {
                val role = state.role ?: pendingRole
                val perms = if (role == TransferRole.RECEIVE) {
                    AppPermissions.receivePermissions()
                } else {
                    AppPermissions.sendPermissions()
                }
                val missing = AppPermissions.missing(context, perms)
                if (missing.isEmpty()) {
                    coordinator.onPermissionsResult(true)
                } else {
                    permissionLauncher.launch(missing.toTypedArray())
                }
            },
        )
    }
}

@Composable
private fun HomeScreen(
    vpnActive: Boolean,
    displayName: String,
    onSaveDisplayName: (String) -> Unit,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    onHistory: () -> Unit,
    onOpenReceivedFolder: () -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(displayName) { mutableStateOf(displayName) }
    val gradient = Brush.verticalGradient(
        listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.background,
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(gradient)
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Image(
            painter = painterResource(R.drawable.ic_logo),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(22.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(22.dp)),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.home_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Spacer(Modifier.height(18.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                .clickable {
                    draft = displayName
                    editing = true
                }
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    displayName.take(1).ifBlank { "快" },
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.display_name_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    displayName,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.Default.Edit,
                contentDescription = stringResource(R.string.display_name_edit),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        AnimatedVisibility(visible = vpnActive, enter = fadeIn(), exit = fadeOut()) {
            Column {
                Spacer(Modifier.height(16.dp))
                VpnBanner()
            }
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onSend,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.action_send), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(
            onClick = onReceive,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(Icons.Default.Devices, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.action_receive), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.home_tip),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.weight(0.55f))
        TextButton(onClick = onOpenReceivedFolder) {
            Icon(Icons.Default.FolderOpen, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_open_received_folder), fontSize = 16.sp)
        }
        TextButton(onClick = onHistory) {
            Icon(Icons.Default.History, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_history), fontSize = 16.sp)
        }
        Spacer(Modifier.height(8.dp))
    }

    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.display_name_edit)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.display_name_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(DisplayNameStore.MAX_LEN) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveDisplayName(draft)
                        editing = false
                    },
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryScreen(
    records: List<HistoryRecord>,
    onBack: () -> Unit,
    onOpen: (HistoryRecord) -> Unit,
    onOpenReceivedFolder: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_history)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = onOpenReceivedFolder) {
                        Icon(
                            Icons.Default.FolderOpen,
                            contentDescription = stringResource(R.string.action_open_received_folder),
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (records.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.history_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.history_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = onOpenReceivedFolder) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_open_received_folder))
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.received_folder_hint, ReceivedFolder.displayPath()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onOpenReceivedFolder,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_open_received_folder))
                }
                records.forEach { record ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(record) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(record.fileName, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = buildString {
                                    append(directionLabel(record.direction))
                                    append(" · ")
                                    append(statusLabel(record.status))
                                    append(" · ")
                                    append(formatBytes(record.sizeBytes))
                                    record.peerName?.takeIf { it.isNotBlank() }?.let {
                                        append(" · ")
                                        append(it)
                                    }
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = formatTime(record.timestampMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionScreen(
    state: SessionUiState,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    onQr: (String) -> Unit,
    onNearby: (NearbyDevice) -> Unit,
    onSwitchHotspot: () -> Unit,
    onOpenWifiPanel: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenReceivedFolder: () -> Unit,
    onRequestPermissions: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (state.role == TransferRole.SEND) {
                stringResource(R.string.action_send)
            } else {
                stringResource(R.string.action_receive)
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        if (state.displayName.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.display_name_as, state.displayName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
        if (state.vpnActive) {
            VpnBanner()
            Spacer(Modifier.height(12.dp))
        }

        when (state.phase) {
            TransferPhase.PERMISSIONS -> {
                PermissionPane(
                    role = state.role,
                    wifiEnabled = state.wifiEnabled,
                    bluetoothEnabled = state.bluetoothEnabled,
                    needsWifiPanel = state.needsWifiPanel,
                    wifiEnableInProgress = state.wifiEnableInProgress,
                    needsBluetoothEnable = state.needsBluetoothEnable,
                    radioHint = state.radioHint,
                    permissionDenied = state.permissionDenied,
                    permissionDeniedHint = state.permissionDeniedHint,
                    locationNeeded = AppPermissions.needsLocationService(context),
                    onGrant = onRequestPermissions,
                    onOpenWifi = onOpenWifiPanel,
                    onEnableBluetooth = onEnableBluetooth,
                    onOpenAppSettings = onOpenAppSettings,
                    onOpenLocation = {
                        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    },
                )
            }
            TransferPhase.PICKING_FILES -> {
                Spacer(Modifier.height(32.dp))
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.send_pick_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.send_pick_hint), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TransferPhase.SCANNING -> {
                Text(stringResource(R.string.nearby_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.nearby_hint),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (state.wifiEnableInProgress && !state.wifiEnabled) {
                    Spacer(Modifier.height(8.dp))
                    WifiEnablingCard(text = state.radioHint ?: stringResource(R.string.wifi_enabling_body))
                } else if (state.needsWifiPanel || !state.wifiEnabled) {
                    Spacer(Modifier.height(8.dp))
                    RadioActionCard(
                        text = state.radioHint ?: stringResource(R.string.wifi_off_body),
                        action = stringResource(R.string.open_wifi_settings),
                        onClick = onOpenWifiPanel,
                    )
                }
                if (state.needsBluetoothEnable || !state.bluetoothEnabled) {
                    Spacer(Modifier.height(8.dp))
                    RadioActionCard(
                        text = stringResource(R.string.bluetooth_off_body),
                        action = stringResource(R.string.open_bluetooth_enable),
                        onClick = onEnableBluetooth,
                    )
                }
                if (state.errorText != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.errorText, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                } else if (state.radioHint != null && state.wifiEnabled && state.bluetoothEnabled) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.radioHint, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(10.dp))
                NearbyList(
                    devices = state.nearbyDevices,
                    onSelect = onNearby,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(168.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.receive_scan_title), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    QrScanner(onQr = onQr)
                }
            }
            TransferPhase.WAITING_PEER -> {
                val modeLabel = state.linkTransport?.labelZh() ?: stringResource(R.string.link_preparing)
                Text(stringResource(R.string.send_waiting_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.link_mode_label, modeLabel),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (state.linkTransport == LinkTransport.LAN) {
                        stringResource(R.string.send_waiting_lan_hint)
                    } else {
                        stringResource(R.string.send_waiting_hint)
                    },
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.usedP2pFallback) {
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.hotspot_fallback), color = MaterialTheme.colorScheme.secondary)
                }
                Spacer(Modifier.height(12.dp))
                state.qrBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "传输二维码",
                        modifier = Modifier
                            .size(232.dp)
                            .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.files_count, state.pickedFiles.size),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.canSwitchToHotspot) {
                    Spacer(Modifier.height(10.dp))
                    FilledTonalButton(
                        onClick = onSwitchHotspot,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.action_switch_hotspot))
                    }
                }
            }
            TransferPhase.PREPARING_LINK, TransferPhase.CONNECTING, TransferPhase.HANDSHAKING -> {
                Spacer(Modifier.height(40.dp))
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Text(state.statusText, textAlign = TextAlign.Center)
                if (state.peerDisplayName != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.connecting_peer, state.peerDisplayName),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TransferPhase.TRANSFERRING -> {
                val progress = state.progress
                Spacer(Modifier.height(20.dp))
                Text(state.statusText, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(16.dp))
                val fraction = if (progress != null && progress.totalSize > 0) {
                    (progress.totalBytes.toFloat() / progress.totalSize.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(10.dp))
                Spacer(Modifier.height(8.dp))
                Text(
                    "${(fraction * 100).toInt()}%",
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(8.dp))
                if (progress != null) {
                    Text("${progress.fileIndex + 1} / ${progress.fileCount}  ${progress.fileName}", textAlign = TextAlign.Center)
                    Text("${formatBytes(progress.totalBytes)} / ${formatBytes(progress.totalSize)}")
                    Text(formatSpeed(progress.bytesPerSecond), fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.keep_screen_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            TransferPhase.SUCCESS -> {
                Spacer(Modifier.height(28.dp))
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (state.role == TransferRole.SEND) {
                        stringResource(R.string.success_send)
                    } else {
                        stringResource(R.string.success_receive)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(state.statusText, textAlign = TextAlign.Center)
                if (state.role == TransferRole.RECEIVE) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.success_receive_folder_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = onOpenReceivedFolder,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_open_received_folder))
                    }
                }
            }
            TransferPhase.FAILED, TransferPhase.CANCELLED -> {
                Spacer(Modifier.height(24.dp))
                Text(
                    if (state.phase == TransferPhase.CANCELLED) {
                        stringResource(R.string.cancelled_title)
                    } else {
                        stringResource(R.string.failed_title)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(state.errorText ?: state.statusText, textAlign = TextAlign.Center)
                if (state.canSwitchToHotspot) {
                    Spacer(Modifier.height(16.dp))
                    FilledTonalButton(
                        onClick = onSwitchHotspot,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.action_switch_hotspot))
                    }
                }
            }
            TransferPhase.IDLE -> Unit
        }

        Spacer(Modifier.weight(1f))
        when (state.phase) {
            TransferPhase.SUCCESS, TransferPhase.FAILED, TransferPhase.CANCELLED -> {
                Button(
                    onClick = onDone,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) { Text(stringResource(R.string.action_done)) }
            }
            TransferPhase.PERMISSIONS, TransferPhase.PICKING_FILES -> {
                OutlinedButton(
                    onClick = onDone,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.action_back)) }
            }
            else -> {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    }
}

@Composable
private fun NearbyList(
    devices: List<NearbyDevice>,
    onSelect: (NearbyDevice) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(10.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (devices.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.nearby_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            devices.forEach { device ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { onSelect(device) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = when (device.source) {
                            NearbySource.LAN_NSD -> Icons.Default.Wifi
                            NearbySource.BLUETOOTH_LE -> Icons.Default.Bluetooth
                            NearbySource.WIFI_DIRECT -> Icons.Default.Wifi
                        },
                        contentDescription = null,
                        tint = when {
                            device.source == NearbySource.BLUETOOTH_LE && device.hasSession ->
                                MaterialTheme.colorScheme.secondary
                            device.source == NearbySource.LAN_NSD ->
                                MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(device.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            device.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WifiEnablingCard(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(text, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RadioActionCard(text: String, action: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
            .padding(12.dp),
    ) {
        Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text(action)
        }
    }
}

@Composable
private fun PermissionPane(
    role: TransferRole?,
    wifiEnabled: Boolean,
    bluetoothEnabled: Boolean,
    needsWifiPanel: Boolean,
    wifiEnableInProgress: Boolean,
    needsBluetoothEnable: Boolean,
    radioHint: String?,
    permissionDenied: Boolean,
    permissionDeniedHint: String?,
    locationNeeded: Boolean,
    onGrant: () -> Unit,
    onOpenWifi: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenLocation: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.Start,
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.permission_trust),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (role == TransferRole.RECEIVE) {
            Text("• ${stringResource(R.string.permission_camera)}")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Text("• ${stringResource(R.string.permission_nearby)}")
            Text("• ${stringResource(R.string.permission_notification)}")
        } else {
            Text("• ${stringResource(R.string.permission_location)}")
        }
        Text("• ${stringResource(R.string.permission_bluetooth)}")
        if (role == TransferRole.RECEIVE && Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            Text("• ${stringResource(R.string.permission_storage)}")
        }
        Spacer(Modifier.height(16.dp))
        if (permissionDenied) {
            Text(
                permissionDeniedHint ?: stringResource(R.string.permission_denied_body),
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_app_settings))
            }
            Spacer(Modifier.height(8.dp))
        }
        if (wifiEnableInProgress && !wifiEnabled) {
            WifiEnablingCard(text = radioHint ?: stringResource(R.string.wifi_enabling_body))
            Spacer(Modifier.height(8.dp))
        } else if (needsWifiPanel || !wifiEnabled) {
            Text(
                radioHint ?: stringResource(R.string.wifi_off_body),
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onOpenWifi, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_wifi_settings))
            }
            Spacer(Modifier.height(8.dp))
        }
        if (needsBluetoothEnable || !bluetoothEnabled) {
            Text(stringResource(R.string.bluetooth_off_body), color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onEnableBluetooth, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_bluetooth_enable))
            }
            Spacer(Modifier.height(8.dp))
        }
        if (locationNeeded) {
            Text(stringResource(R.string.location_off_body), color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onOpenLocation, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_location_settings))
            }
            Spacer(Modifier.height(8.dp))
        }
        Button(onClick = onGrant, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text(
                if (permissionDenied) {
                    stringResource(R.string.action_grant_retry)
                } else {
                    stringResource(R.string.action_grant)
                },
            )
        }
    }
}

@Composable
private fun VpnBanner() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.vpn_banner_title), fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.vpn_banner_body), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun directionLabel(direction: HistoryDirection): String =
    if (direction == HistoryDirection.SENT) "发送" else "接收"

private fun statusLabel(status: HistoryStatus): String = when (status) {
    HistoryStatus.SUCCESS -> "成功"
    HistoryStatus.FAILED -> "失败"
    HistoryStatus.CANCELLED -> "已取消"
}

private fun formatTime(ms: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))
}

private fun openReceivedFolder(context: android.content.Context) {
    val result = try {
        ReceivedFolder.openInFileManager(context)
    } catch (_: Exception) {
        ReceivedFolder.OpenResult(
            opened = false,
            message = "无法打开文件夹。请用系统文件应用进入：${ReceivedFolder.displayPath()}",
        )
    }
    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
}

private fun openHistoryRecord(context: android.content.Context, record: HistoryRecord) {
    val raw = record.savedUri
    if (raw.isNullOrBlank()) {
        Toast.makeText(context, context.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri = Uri.parse(raw)
        val viewUri = if (uri.scheme == "file") {
            val file = File(uri.path ?: "")
            FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        } else {
            uri
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(viewUri, record.mimeType ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
    }
}
