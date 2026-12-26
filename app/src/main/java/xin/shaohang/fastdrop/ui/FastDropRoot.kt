package xin.shaohang.fastdrop.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import xin.shaohang.fastdrop.ui.components.AppBackdrop
import xin.shaohang.fastdrop.ui.components.AvatarBadge
import xin.shaohang.fastdrop.ui.components.EmptyState
import xin.shaohang.fastdrop.ui.components.HeroPanel
import xin.shaohang.fastdrop.ui.components.HintText
import xin.shaohang.fastdrop.ui.components.HomePrimaryTile
import xin.shaohang.fastdrop.ui.components.PrimaryActionButton
import xin.shaohang.fastdrop.ui.components.QuietButton
import xin.shaohang.fastdrop.ui.components.ScreenScaffold
import xin.shaohang.fastdrop.ui.components.SecondaryActionButton
import xin.shaohang.fastdrop.ui.components.SecondaryChip
import xin.shaohang.fastdrop.ui.components.SectionLabel
import xin.shaohang.fastdrop.ui.components.SoftCard
import xin.shaohang.fastdrop.ui.components.StatusBanner
import xin.shaohang.fastdrop.ui.components.TextActionButton
import xin.shaohang.fastdrop.ui.scanner.QrScanner
import xin.shaohang.fastdrop.ui.theme.Brand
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

    BackHandler(enabled = state.screen != AppScreen.HOME) {
        when (state.screen) {
            AppScreen.HISTORY -> coordinator.backHome()
            AppScreen.SESSION -> {
                when (state.phase) {
                    TransferPhase.SUCCESS, TransferPhase.FAILED, TransferPhase.CANCELLED,
                    TransferPhase.PERMISSIONS, TransferPhase.PICKING_FILES,
                    -> coordinator.backHome()
                    else -> coordinator.cancel()
                }
            }
            AppScreen.HOME -> Unit
        }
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

    AppBackdrop {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val viewportHeight = maxHeight
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(viewportHeight)
                    .padding(horizontal = 22.dp)
                    .padding(top = 12.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_logo),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(24.dp)),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.home_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(22.dp))
                SoftCard(
                    onClick = {
                        draft = displayName
                        editing = true
                    },
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarBadge(letter = displayName)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.display_name_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                displayName,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = stringResource(R.string.display_name_edit),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                AnimatedVisibility(visible = vpnActive, enter = fadeIn(), exit = fadeOut()) {
                    Column {
                        Spacer(Modifier.height(12.dp))
                        StatusBanner(
                            title = stringResource(R.string.vpn_banner_title),
                            body = stringResource(R.string.vpn_banner_body),
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                HomePrimaryTile(
                    title = stringResource(R.string.action_send),
                    subtitle = stringResource(R.string.action_send_hint),
                    icon = Icons.AutoMirrored.Filled.Send,
                    onClick = onSend,
                )
                Spacer(Modifier.height(12.dp))
                HomePrimaryTile(
                    title = stringResource(R.string.action_receive),
                    subtitle = stringResource(R.string.action_receive_hint),
                    icon = Icons.Default.Download,
                    onClick = onReceive,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SecondaryChip(
                        text = stringResource(R.string.action_open_received_folder_short),
                        icon = Icons.Default.FolderOpen,
                        onClick = onOpenReceivedFolder,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryChip(
                        text = stringResource(R.string.action_history),
                        icon = Icons.Default.History,
                        onClick = onHistory,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            }
        }
    }

    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    stringResource(R.string.display_name_edit),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Column {
                    HintText(stringResource(R.string.display_name_hint))
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(DisplayNameStore.MAX_LEN) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        ),
                    )
                }
            },
            confirmButton = {
                TextActionButton(
                    text = stringResource(R.string.action_save),
                    onClick = {
                        onSaveDisplayName(draft)
                        editing = false
                    },
                    emphasized = true,
                )
            },
            dismissButton = {
                TextActionButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = { editing = false },
                )
            },
        )
    }
}

@Composable
private fun HistoryScreen(
    records: List<HistoryRecord>,
    onBack: () -> Unit,
    onOpen: (HistoryRecord) -> Unit,
    onOpenReceivedFolder: () -> Unit,
) {
    ScreenScaffold(
        title = stringResource(R.string.action_history),
        onBack = onBack,
        actions = {
            IconButton(onClick = onOpenReceivedFolder) {
                Icon(
                    Icons.Default.FolderOpen,
                    contentDescription = stringResource(R.string.action_open_received_folder),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
    ) {
        if (records.isEmpty()) {
            EmptyState(
                icon = Icons.Default.History,
                title = stringResource(R.string.history_empty),
                body = stringResource(R.string.history_empty_hint),
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                action = {
                    SecondaryActionButton(
                        text = stringResource(R.string.action_open_received_folder),
                        onClick = onOpenReceivedFolder,
                        icon = Icons.Default.FolderOpen,
                    )
                },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SoftCard(
                    onClick = onOpenReceivedFolder,
                    tonal = true,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.action_open_received_folder),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(R.string.received_folder_hint, ReceivedFolder.displayPath()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                records.forEach { record ->
                    SoftCard(onClick = { onOpen(record) }, contentPadding = PaddingValues(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val sent = record.direction == HistoryDirection.SENT
                            val failed = record.status == HistoryStatus.FAILED
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            failed -> MaterialTheme.colorScheme.errorContainer
                                            sent -> MaterialTheme.colorScheme.primaryContainer
                                            else -> MaterialTheme.colorScheme.secondaryContainer
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (sent) {
                                        Icons.AutoMirrored.Filled.Send
                                    } else {
                                        Icons.Default.Download
                                    },
                                    contentDescription = directionLabel(record.direction),
                                    tint = when {
                                        failed -> MaterialTheme.colorScheme.onErrorContainer
                                        sent -> MaterialTheme.colorScheme.onPrimaryContainer
                                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    record.fileName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    buildString {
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
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (record.status == HistoryStatus.FAILED) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    formatTime(record.timestampMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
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
    val title = if (state.role == TransferRole.SEND) {
        stringResource(R.string.action_send)
    } else {
        stringResource(R.string.action_receive)
    }

    ScreenScaffold(
        title = title,
        onBack = {
            when (state.phase) {
                TransferPhase.SUCCESS, TransferPhase.FAILED, TransferPhase.CANCELLED,
                TransferPhase.PERMISSIONS, TransferPhase.PICKING_FILES,
                -> onDone()
                else -> onCancel()
            }
        },
    ) {
        if (state.displayName.isNotBlank()) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(99.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvatarBadge(letter = state.displayName, size = 28.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.display_name_as, state.displayName),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(14.dp))
        }
        if (state.vpnActive) {
            StatusBanner(
                title = stringResource(R.string.vpn_banner_title),
                body = stringResource(R.string.vpn_banner_body),
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(12.dp))
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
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
                        grantLabel = if (state.permissionDenied) {
                            stringResource(R.string.action_grant_retry)
                        } else {
                            stringResource(R.string.action_grant)
                        },
                        onOpenWifi = onOpenWifiPanel,
                        onEnableBluetooth = onEnableBluetooth,
                        onOpenAppSettings = onOpenAppSettings,
                        onOpenLocation = {
                            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        },
                        onGrant = onRequestPermissions,
                        onBack = onDone,
                    )
                }
                TransferPhase.PICKING_FILES -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        HeroPanel {
                            CircularProgressIndicator(
                                modifier = Modifier.size(40.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 3.dp,
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(stringResource(R.string.send_pick_title), style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.height(8.dp))
                            HintText(stringResource(R.string.send_pick_hint), center = true)
                        }
                    }
                }
                TransferPhase.SCANNING -> {
                    val receiving = state.role == TransferRole.RECEIVE
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        RadioHints(
                            wifiEnabled = state.wifiEnabled,
                            bluetoothEnabled = state.bluetoothEnabled,
                            needsWifiPanel = state.needsWifiPanel,
                            wifiEnableInProgress = state.wifiEnableInProgress,
                            needsBluetoothEnable = state.needsBluetoothEnable,
                            radioHint = state.radioHint,
                            errorText = state.errorText,
                            onOpenWifi = onOpenWifiPanel,
                            onEnableBluetooth = onEnableBluetooth,
                        )
                        if (receiving) {
                            ScanPanel(onQr = onQr, tall = true)
                            Spacer(Modifier.height(18.dp))
                            SectionLabel(stringResource(R.string.nearby_title))
                            HintText(stringResource(R.string.nearby_hint_receive))
                            Spacer(Modifier.height(10.dp))
                            NearbyList(
                                devices = state.nearbyDevices,
                                onSelect = onNearby,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            SectionLabel(stringResource(R.string.nearby_title))
                            HintText(stringResource(R.string.nearby_hint))
                            Spacer(Modifier.height(10.dp))
                            NearbyList(
                                devices = state.nearbyDevices,
                                onSelect = onNearby,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(18.dp))
                            ScanPanel(onQr = onQr, tall = false)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
                TransferPhase.WAITING_PEER -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            stringResource(R.string.send_waiting_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Spacer(Modifier.height(10.dp))
                        val modeLabel = state.linkTransport?.labelZh() ?: stringResource(R.string.link_preparing)
                        Text(
                            stringResource(R.string.link_mode_label, modeLabel),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        HintText(
                            if (state.linkTransport == LinkTransport.LAN) {
                                stringResource(R.string.send_waiting_lan_hint)
                            } else {
                                stringResource(R.string.send_waiting_hint)
                            },
                            center = true,
                        )
                        if (state.usedP2pFallback) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.hotspot_fallback),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                        state.qrBitmap?.let { bmp ->
                            SoftCard(contentPadding = PaddingValues(20.dp)) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "传输二维码",
                                    modifier = Modifier
                                        .size(236.dp)
                                        .align(Alignment.CenterHorizontally)
                                        .background(
                                            androidx.compose.ui.graphics.Color.White,
                                            RoundedCornerShape(16.dp),
                                        )
                                        .padding(12.dp),
                                )
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    stringResource(R.string.files_count, state.pickedFiles.size),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.CenterHorizontally),
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        SoftCard(tonal = true, contentPadding = PaddingValues(16.dp)) {
                            Text(
                                stringResource(R.string.send_waiting_steps_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Spacer(Modifier.height(8.dp))
                            HintText(stringResource(R.string.send_waiting_steps))
                        }
                        if (state.canSwitchToHotspot) {
                            Spacer(Modifier.height(14.dp))
                            SecondaryActionButton(
                                text = stringResource(R.string.action_switch_hotspot),
                                onClick = onSwitchHotspot,
                            )
                        }
                    }
                }
                TransferPhase.PREPARING_LINK, TransferPhase.CONNECTING, TransferPhase.HANDSHAKING -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        HeroPanel {
                            Box(
                                modifier = Modifier.size(84.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(84.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.primaryContainer,
                                    strokeWidth = 5.dp,
                                )
                                if (state.peerDisplayName != null) {
                                    AvatarBadge(letter = state.peerDisplayName, size = 44.dp)
                                }
                            }
                            Spacer(Modifier.height(18.dp))
                            Text(
                                state.statusText.ifBlank { stringResource(R.string.connecting) },
                                style = MaterialTheme.typography.titleLarge,
                                textAlign = TextAlign.Center,
                            )
                            if (state.peerDisplayName != null) {
                                Spacer(Modifier.height(8.dp))
                                HintText(stringResource(R.string.connecting_peer, state.peerDisplayName), center = true)
                            }
                        }
                    }
                }
                TransferPhase.TRANSFERRING -> {
                    val progress = state.progress
                    val fraction = if (progress != null && progress.totalSize > 0) {
                        (progress.totalBytes.toFloat() / progress.totalSize.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        HeroPanel {
                            if (state.peerDisplayName != null) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AvatarBadge(letter = state.peerDisplayName, size = 24.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        stringResource(R.string.connecting_peer, state.peerDisplayName),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(16.dp))
                            }
                            Text(
                                state.statusText.ifBlank { stringResource(R.string.transferring) },
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "${(fraction * 100).toInt()}%",
                                style = MaterialTheme.typography.displaySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(14.dp))
                            TransferProgressBar(fraction = fraction)
                            Spacer(Modifier.height(12.dp))
                            if (progress != null) {
                                Text(
                                    formatSpeed(progress.bytesPerSecond),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${formatBytes(progress.totalBytes)} / ${formatBytes(progress.totalSize)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (progress != null) {
                            Spacer(Modifier.height(12.dp))
                            SoftCard(contentPadding = PaddingValues(16.dp)) {
                                Text(
                                    stringResource(R.string.transfer_current_file),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    progress.fileName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${progress.fileIndex + 1} / ${progress.fileCount}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        "${formatBytes(progress.fileBytes)} / ${formatBytes(progress.fileSize)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        HintText(stringResource(R.string.keep_screen_hint), center = true)
                    }
                }
                TransferPhase.SUCCESS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Spacer(Modifier.height(8.dp))
                        HeroPanel {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(Brand.Success.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(40.dp),
                                    tint = Brand.Success,
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                if (state.role == TransferRole.SEND) {
                                    stringResource(R.string.success_send)
                                } else {
                                    stringResource(R.string.success_receive)
                                },
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Spacer(Modifier.height(8.dp))
                            HintText(state.statusText, center = true)
                            if (state.role == TransferRole.RECEIVE) {
                                Spacer(Modifier.height(6.dp))
                                HintText(stringResource(R.string.success_receive_folder_hint), center = true)
                            }
                        }
                        if (state.role == TransferRole.RECEIVE) {
                            Spacer(Modifier.height(14.dp))
                            SecondaryActionButton(
                                text = stringResource(R.string.action_open_received_folder),
                                onClick = onOpenReceivedFolder,
                                icon = Icons.Default.FolderOpen,
                            )
                        }
                    }
                }
                TransferPhase.FAILED, TransferPhase.CANCELLED -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Spacer(Modifier.height(8.dp))
                        HeroPanel {
                            val failed = state.phase == TransferPhase.FAILED
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (failed) {
                                            MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(36.dp),
                                    tint = if (failed) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                if (state.phase == TransferPhase.CANCELLED) {
                                    stringResource(R.string.cancelled_title)
                                } else {
                                    stringResource(R.string.failed_title)
                                },
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Spacer(Modifier.height(8.dp))
                            HintText(
                                state.errorText?.takeIf { it.isNotBlank() }
                                    ?: state.statusText.takeIf { it.isNotBlank() && it != state.phase.name }
                                    ?: stringResource(
                                        if (state.phase == TransferPhase.CANCELLED) {
                                            R.string.cancelled_title
                                        } else {
                                            R.string.failed_title
                                        },
                                    ),
                                center = true,
                            )
                        }
                        if (state.canSwitchToHotspot) {
                            Spacer(Modifier.height(14.dp))
                            SecondaryActionButton(
                                text = stringResource(R.string.action_switch_hotspot),
                                onClick = onSwitchHotspot,
                            )
                        }
                    }
                }
                TransferPhase.IDLE -> Unit
            }
        }

        if (state.phase != TransferPhase.PERMISSIONS) {
            Spacer(Modifier.height(12.dp))
            when (state.phase) {
                TransferPhase.SUCCESS, TransferPhase.FAILED, TransferPhase.CANCELLED -> {
                    PrimaryActionButton(text = stringResource(R.string.action_done), onClick = onDone)
                }
                TransferPhase.PICKING_FILES -> {
                    QuietButton(text = stringResource(R.string.action_back), onClick = onDone)
                }
                else -> {
                    QuietButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onCancel,
                    )
                }
            }
        }
    }
}

@Composable
private fun RadioHints(
    wifiEnabled: Boolean,
    bluetoothEnabled: Boolean,
    needsWifiPanel: Boolean,
    wifiEnableInProgress: Boolean,
    needsBluetoothEnable: Boolean,
    radioHint: String?,
    errorText: String?,
    onOpenWifi: () -> Unit,
    onEnableBluetooth: () -> Unit,
) {
    if (wifiEnableInProgress && !wifiEnabled) {
        SoftCard(tonal = true, contentPadding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    radioHint ?: stringResource(R.string.wifi_enabling_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
    } else if (needsWifiPanel || !wifiEnabled) {
        SoftCard(
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            Text(
                stringResource(R.string.wifi_off_title_short),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            HintText(radioHint ?: stringResource(R.string.wifi_off_body))
            Spacer(Modifier.height(12.dp))
            QuietButton(text = stringResource(R.string.open_wifi_settings), onClick = onOpenWifi)
        }
    }
    if (needsBluetoothEnable || !bluetoothEnabled) {
        SoftCard(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.bluetooth_off_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.bluetooth_off_short),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(10.dp))
                TextActionButton(
                    text = stringResource(R.string.open_bluetooth_enable),
                    onClick = onEnableBluetooth,
                    emphasized = true,
                )
            }
        }
    }
    if (errorText != null) {
        Text(
            errorText,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        )
    } else if (radioHint != null && wifiEnabled && bluetoothEnabled) {
        HintText(radioHint, center = true, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
    }
}

@Composable
private fun NearbyList(
    devices: List<NearbyDevice>,
    onSelect: (NearbyDevice) -> Unit,
    modifier: Modifier = Modifier,
) {
    SoftCard(modifier = modifier, contentPadding = PaddingValues(vertical = 4.dp)) {
        if (devices.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.nearby_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            devices.forEachIndexed { index, device ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(device) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = when (device.source) {
                                NearbySource.LAN_NSD -> Icons.Default.Wifi
                                NearbySource.BLUETOOTH_LE -> Icons.Default.Bluetooth
                                NearbySource.WIFI_DIRECT -> Icons.Default.Wifi
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            device.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            device.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (index != devices.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 66.dp, end = 14.dp)
                            .height(1.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }
            }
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
    grantLabel: String,
    onOpenWifi: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenLocation: () -> Unit,
    onGrant: () -> Unit,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SoftCard(contentPadding = PaddingValues(18.dp)) {
                    Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    HintText(stringResource(R.string.permission_trust))
                    Spacer(Modifier.height(8.dp))
                    if (role == TransferRole.RECEIVE) {
                        PermissionRow(Icons.Default.PhotoCamera, stringResource(R.string.permission_camera))
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        PermissionRow(Icons.Default.Wifi, stringResource(R.string.permission_nearby))
                        PermissionRow(Icons.Default.Notifications, stringResource(R.string.permission_notification))
                    } else {
                        PermissionRow(Icons.Default.LocationOn, stringResource(R.string.permission_location))
                    }
                    PermissionRow(Icons.Default.Bluetooth, stringResource(R.string.permission_bluetooth))
                    if (role == TransferRole.RECEIVE && Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                        PermissionRow(Icons.Default.SdStorage, stringResource(R.string.permission_storage))
                    }
                }
                if (permissionDenied) {
                    SoftCard {
                        StatusBanner(
                            title = stringResource(R.string.permission_denied_title),
                            body = permissionDeniedHint ?: stringResource(R.string.permission_denied_body),
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.height(10.dp))
                        QuietButton(text = stringResource(R.string.open_app_settings), onClick = onOpenAppSettings)
                    }
                }
                RadioHints(
                    wifiEnabled = wifiEnabled,
                    bluetoothEnabled = bluetoothEnabled,
                    needsWifiPanel = needsWifiPanel,
                    wifiEnableInProgress = wifiEnableInProgress,
                    needsBluetoothEnable = needsBluetoothEnable,
                    radioHint = radioHint,
                    errorText = null,
                    onOpenWifi = onOpenWifi,
                    onEnableBluetooth = onEnableBluetooth,
                )
                if (locationNeeded) {
                    SoftCard {
                        StatusBanner(
                            title = stringResource(R.string.location_off_title),
                            body = stringResource(R.string.location_off_body),
                        )
                        Spacer(Modifier.height(10.dp))
                        QuietButton(text = stringResource(R.string.open_location_settings), onClick = onOpenLocation)
                    }
                }
                SoftCard(tonal = true, contentPadding = PaddingValues(16.dp)) {
                    HintText(stringResource(R.string.permission_ready_hint))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        PrimaryActionButton(text = grantLabel, onClick = onGrant)
        Spacer(Modifier.height(8.dp))
        QuietButton(text = stringResource(R.string.action_back), onClick = onBack)
    }
}

@Composable
private fun PermissionRow(icon: ImageVector, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ScanPanel(onQr: (String) -> Unit, tall: Boolean) {
    SectionLabel(stringResource(R.string.receive_scan_title))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (tall) 300.dp else 228.dp)
            .clip(MaterialTheme.shapes.large)
            .background(Color(0xFF0B1220)),
    ) {
        QrScanner(onQr = onQr, modifier = Modifier.fillMaxSize())
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                    ),
                )
                .padding(top = 32.dp, bottom = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.receive_scan_hint),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun TransferProgressBar(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(10.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(MaterialTheme.colorScheme.primary)
                .align(Alignment.CenterStart),
        )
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
