package com.d3vle0.wifi.ui.screens.discovery

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.d3vle0.wifi.domain.model.DiscoveredSession
import com.d3vle0.wifi.domain.model.ErrorActionType
import com.d3vle0.wifi.domain.model.SessionConnectionState
import com.d3vle0.wifi.ui.components.ActionableErrorBanner
import com.d3vle0.wifi.ui.components.ConnectionStatusPill
import com.d3vle0.wifi.ui.components.ParticipantAvatar
import com.d3vle0.wifi.ui.components.PermissionGateCard
import com.d3vle0.wifi.ui.components.WifiLogoMark
import com.d3vle0.wifi.util.PermissionHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoveryScreen(
    onOpenSettings: () -> Unit,
    viewModel: DiscoveryViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var hasNearbyPerms by remember {
        mutableStateOf(PermissionHelper.hasNearbyPermissions(context))
    }
    var hasRequestedOnce by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasRequestedOnce = true
        hasNearbyPerms = PermissionHelper.hasNearbyPermissions(context)
        if (hasNearbyPerms) {
            viewModel.onPermissionsReady()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = PermissionHelper.hasNearbyPermissions(context)
                hasNearbyPerms = granted
                if (granted) {
                    viewModel.onPermissionsReady()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(hasNearbyPerms) {
        if (hasNearbyPerms) {
            viewModel.onPermissionsReady()
        }
    }

    val permanentlyDenied = remember(hasNearbyPerms, hasRequestedOnce) {
        if (hasNearbyPerms || !hasRequestedOnce) {
            false
        } else {
            val activity = context as? Activity
            val missing = PermissionHelper.getMissingNearbyPermissions(context)
            activity != null && missing.any { perm ->
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, perm)
            }
        }
    }

    if (uiState.showCreateDialog) {
        CreateSessionDialog(
            sessionName = uiState.sessionNameInput,
            defaultSessionName = uiState.defaultSessionName,
            isCreating = uiState.isCreatingSession,
            onNameChange = viewModel::onSessionNameChanged,
            onDismiss = viewModel::dismissCreateSessionDialog,
            onConfirm = viewModel::createSession
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WifiLogoMark(size = 30.dp)
                        Column {
                            Text(
                                text = "WIFI",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            if (uiState.nickname.isNotBlank()) {
                                Text(
                                    text = uiState.nickname,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (hasNearbyPerms) {
                        IconButton(onClick = viewModel::refreshDiscovery) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Refresh discovery"
                            )
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "Settings"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                ActionableErrorBanner(
                    error = uiState.bannerError,
                    onActionClick = { error ->
                        when (error.actionType) {
                            ErrorActionType.ENABLE_BLUETOOTH -> openBluetoothSettings(context)
                            ErrorActionType.ENABLE_WIFI -> openWifiSettings(context)
                            ErrorActionType.REQUEST_PERMISSIONS -> {
                                permissionLauncher.launch(
                                    PermissionHelper.getAllSessionRuntimePermissions().toTypedArray()
                                )
                            }
                            ErrorActionType.OPEN_APP_SETTINGS -> openAppDetailsSettings(context)
                            ErrorActionType.RETRY_DISCOVERY -> viewModel.refreshDiscovery()
                            else -> viewModel.dismissError()
                        }
                    },
                    onDismiss = viewModel::dismissError
                )
            }

            if (!hasNearbyPerms) {
                item {
                    PermissionGateCard(
                        rationales = PermissionHelper.getPermissionRationales(),
                        permanentlyDenied = permanentlyDenied,
                        onRequestPermissions = {
                            permissionLauncher.launch(
                                PermissionHelper.getAllSessionRuntimePermissions().toTypedArray()
                            )
                        },
                        onOpenSettings = { openAppDetailsSettings(context) }
                    )
                }
            } else {
                if (!uiState.radioStatus.isBluetoothEnabled && uiState.radioStatus.isBluetoothSupported) {
                    item {
                        RadioWarningRow(
                            isBluetooth = true,
                            onOpenSettings = { openBluetoothSettings(context) }
                        )
                    }
                } else if (!uiState.radioStatus.isWifiEnabled && uiState.radioStatus.isWifiSupported) {
                    item {
                        RadioWarningRow(
                            isBluetooth = false,
                            onOpenSettings = { openWifiSettings(context) }
                        )
                    }
                }

                item {
                    Button(
                        onClick = viewModel::openCreateSessionDialog,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Create Session",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Nearby Sessions",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        ConnectionStatusPill(
                            state = if (uiState.isDiscovering) {
                                SessionConnectionState.DISCOVERING
                            } else {
                                SessionConnectionState.IDLE
                            },
                            participantCount = uiState.discoveredSessions.size,
                            isHost = false
                        )
                    }
                }

                if (uiState.discoveredSessions.isEmpty()) {
                    item {
                        EmptyDiscoveryState(
                            isDiscovering = uiState.isDiscovering,
                            onRefresh = viewModel::refreshDiscovery
                        )
                    }
                } else {
                    items(
                        items = uiState.discoveredSessions,
                        key = { it.endpointId }
                    ) { session ->
                        DiscoveredSessionRow(
                            session = session,
                            onJoin = { viewModel.joinSession(session) }
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveredSessionRow(
    session: DiscoveredSession,
    onJoin: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ParticipantAvatar(
            nickname = session.hostNickname,
            nodeId = session.hostNodeId,
            size = 44.dp
        )

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = session.sessionName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = session.hostNickname,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Groups,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${session.participantCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        FilledTonalButton(
            onClick = onJoin,
            enabled = !session.isConnecting,
            shape = RoundedCornerShape(12.dp)
        ) {
            if (session.isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Joining")
            } else {
                Text("Join")
            }
        }
    }
}

@Composable
private fun EmptyDiscoveryState(
    isDiscovering: Boolean,
    onRefresh: () -> Unit
) {
    val pulseScale = if (isDiscovering) {
        val transition = rememberInfiniteTransition(label = "radar_pulse")
        val anim by transition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200),
                repeatMode = RepeatMode.Reverse
            ),
            label = "radar_scale"
        )
        anim
    } else {
        1f
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Radar,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .size(36.dp)
                .scale(pulseScale)
        )

        Text(
            text = if (isDiscovering) {
                "Searching for nearby sessions"
            } else {
                "No nearby sessions"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        TextButton(onClick = onRefresh) {
            Icon(
                imageVector = Icons.Outlined.Refresh,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (isDiscovering) "Refresh" else "Start Scanning")
        }
    }
}

@Composable
private fun RadioWarningRow(
    isBluetooth: Boolean,
    onOpenSettings: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (isBluetooth) Icons.Outlined.BluetoothDisabled else Icons.Outlined.WifiOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                text = if (isBluetooth) "Bluetooth is off" else "Wi-Fi is off",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpenSettings) {
                Text("Enable")
            }
        }
    }
}

@Composable
private fun CreateSessionDialog(
    sessionName: String,
    defaultSessionName: String,
    isCreating: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isCreating) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Create Session",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            OutlinedTextField(
                value = sessionName,
                onValueChange = onNameChange,
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = { Text(defaultSessionName) },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isCreating
            ) {
                if (isCreating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text("Start")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isCreating
            ) {
                Text("Cancel")
            }
        }
    )
}

fun openBluetoothSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

fun openWifiSettings(context: Context) {
    runCatching {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

fun openAppDetailsSettings(context: Context) {
    runCatching {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
