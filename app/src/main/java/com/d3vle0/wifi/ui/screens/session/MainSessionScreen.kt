package com.d3vle0.wifi.ui.screens.session

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.d3vle0.wifi.domain.model.ErrorActionType
import com.d3vle0.wifi.domain.model.SessionConnectionState
import com.d3vle0.wifi.ui.components.ActionableErrorBanner
import com.d3vle0.wifi.ui.components.ConnectionStatusPill
import com.d3vle0.wifi.ui.navigation.SessionTab
import com.d3vle0.wifi.ui.screens.discovery.openAppDetailsSettings
import com.d3vle0.wifi.ui.screens.discovery.openBluetoothSettings
import com.d3vle0.wifi.ui.screens.discovery.openWifiSettings
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainSessionScreen(
    initialTabRequest: SessionTab?,
    onConsumedInitialTabRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onSessionExited: () -> Unit,
    viewModel: SessionViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    // Pressing system Back minimizes the app while keeping the Foreground Service session alive!
    BackHandler(enabled = uiState.session != null) {
        (context as? Activity)?.moveTaskToBack(true)
    }

    LaunchedEffect(initialTabRequest) {
        if (initialTabRequest != null) {
            viewModel.selectTab(initialTabRequest)
            onConsumedInitialTabRequest()
        }
    }

    val pickDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onFilePickedForSharing(uri)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        viewModel.onExportDestinationSelected(uri)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is SessionUiEvent.ShowSnackbar -> {
                    snackbarHostState.showSnackbar(event.message)
                }
                is SessionUiEvent.OpenLocalFile -> {
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(event.contentUri, event.mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        context.startActivity(Intent.createChooser(viewIntent, "Open received file"))
                    } catch (_: ActivityNotFoundException) {
                        snackbarHostState.showSnackbar("No app installed to open this file type. Use Share or Save Copy.")
                    }
                }
                is SessionUiEvent.ShareLocalFile -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = event.mimeType
                        putExtra(Intent.EXTRA_STREAM, event.contentUri)
                        putExtra(Intent.EXTRA_SUBJECT, event.fileName)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching {
                        context.startActivity(
                            Intent.createChooser(shareIntent, "Share ${event.fileName}")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.onFailure {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("Unable to launch share sheet.")
                        }
                    }
                }
                SessionUiEvent.SessionLeft -> {
                    onSessionExited()
                }
            }
        }
    }

    if (uiState.showLeaveDialog) {
        LeaveSessionConfirmDialog(
            isHost = uiState.session?.isHost == true,
            sessionName = uiState.session?.sessionName.orEmpty(),
            onDismiss = viewModel::dismissLeaveConfirmation,
            onConfirmLeave = viewModel::confirmLeaveSession
        )
    }

    val session = uiState.session
    val connectedOthersCount = uiState.participants.count { !it.isSelf && it.isActivelyConnected }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text(
                            text = session?.sessionName ?: "Offline Session",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (session?.isHost == true) {
                                    "Hosting"
                                } else {
                                    "Host: ${session?.creatorNickname.orEmpty()}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    ConnectionStatusPill(
                        state = session?.connectionState ?: SessionConnectionState.IDLE,
                        participantCount = uiState.activeParticipantCount,
                        isHost = session?.isHost == true
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "Settings"
                        )
                    }
                    IconButton(onClick = viewModel::requestLeaveConfirmation) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ExitToApp,
                            contentDescription = "Leave Session",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                SessionTab.entries.forEach { tab ->
                    val selected = uiState.selectedTab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { viewModel.selectTab(tab) },
                        icon = {
                            when (tab) {
                                SessionTab.CHAT -> {
                                    Icon(
                                        imageVector = if (selected) Icons.Filled.ChatBubble else Icons.Outlined.ChatBubbleOutline,
                                        contentDescription = tab.label
                                    )
                                }
                                SessionTab.FILES -> {
                                    BadgedBox(
                                        badge = {
                                            if (uiState.pendingIncomingFilesCount > 0) {
                                                Badge {
                                                    Text("${uiState.pendingIncomingFilesCount}")
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) Icons.Filled.Folder else Icons.Outlined.Folder,
                                            contentDescription = tab.label
                                        )
                                    }
                                }
                                SessionTab.PARTICIPANTS -> {
                                    BadgedBox(
                                        badge = {
                                            if (uiState.activeParticipantCount > 1) {
                                                Badge(
                                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                                ) {
                                                    Text("${uiState.activeParticipantCount}")
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) Icons.Filled.Groups else Icons.Outlined.Groups,
                                            contentDescription = tab.label
                                        )
                                    }
                                }
                            }
                        },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            ActionableErrorBanner(
                error = uiState.bannerError,
                onActionClick = { err ->
                    when (err.actionType) {
                        ErrorActionType.ENABLE_BLUETOOTH -> openBluetoothSettings(context)
                        ErrorActionType.ENABLE_WIFI -> openWifiSettings(context)
                        ErrorActionType.OPEN_APP_SETTINGS,
                        ErrorActionType.REQUEST_PERMISSIONS -> openAppDetailsSettings(context)
                        ErrorActionType.RETRY_RECONNECT -> viewModel.triggerReconnect()
                        ErrorActionType.LEAVE_SESSION -> viewModel.confirmLeaveSession()
                        else -> viewModel.dismissBannerError()
                    }
                },
                onDismiss = viewModel::dismissBannerError
            )

            Crossfade(
                targetState = uiState.selectedTab,
                modifier = Modifier.weight(1f),
                label = "session_tab_crossfade"
            ) { tab ->
                when (tab) {
                    SessionTab.CHAT -> ChatTabContent(
                        messages = uiState.messages,
                        messageInput = uiState.messageInput,
                        isSending = uiState.isSendingMessage,
                        connectionState = session?.connectionState ?: SessionConnectionState.IDLE,
                        isHost = session?.isHost == true,
                        onInputChange = viewModel::onMessageInputChanged,
                        onSendClick = viewModel::sendMessage
                    )

                    SessionTab.FILES -> FilesTabContent(
                        transfers = uiState.fileTransfers,
                        isPreparingFile = uiState.isPreparingFile,
                        connectedOthersCount = connectedOthersCount,
                        onPickFileClick = {
                            pickDocumentLauncher.launch(arrayOf("*/*"))
                        },
                        onAcceptFile = viewModel::acceptIncomingFile,
                        onRejectFile = viewModel::rejectIncomingFile,
                        onCancelTransfer = viewModel::cancelTransfer,
                        onRetryTransfer = viewModel::retryTransfer,
                        onOpenFile = viewModel::openCompletedFile,
                        onShareFile = viewModel::shareCompletedFileExternally,
                        onSaveFileCopy = { transfer ->
                            viewModel.markPendingExportTransfer(transfer.transferId)
                            createDocumentLauncher.launch(transfer.fileName)
                        }
                    )

                    SessionTab.PARTICIPANTS -> ParticipantsTabContent(
                        session = session,
                        participants = uiState.participants
                    )
                }
            }
        }
    }
}

@Composable
fun LeaveSessionConfirmDialog(
    isHost: Boolean,
    sessionName: String,
    onDismiss: () -> Unit,
    onConfirmLeave: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (isHost) "End Group Session?" else "Leave Session?",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Text(
                text = if (isHost) {
                    "End \"$sessionName\" for all participants?"
                } else {
                    "Leave \"$sessionName\"?"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmLeave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(if (isHost) "End Session" else "Leave Session")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Stay Connected")
            }
        }
    )
}
