package com.d3vle0.wifi.ui.screens.session

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.d3vle0.wifi.domain.model.Participant
import com.d3vle0.wifi.domain.model.ParticipantConnectionStatus
import com.d3vle0.wifi.domain.model.WifiSession
import com.d3vle0.wifi.ui.components.ParticipantAvatar
import com.d3vle0.wifi.ui.theme.StatusOnlineGreen
import com.d3vle0.wifi.ui.theme.StatusOnlineGreenDark
import com.d3vle0.wifi.ui.theme.StatusWarningAmber
import com.d3vle0.wifi.ui.theme.StatusWarningAmberDark
import com.d3vle0.wifi.util.FormatUtils

@Composable
fun ParticipantsTabContent(
    session: WifiSession?,
    participants: List<Participant>,
    modifier: Modifier = Modifier
) {
    val visibleParticipants = participants.filter {
        it.status == ParticipantConnectionStatus.CONNECTED || it.isSelf
    }
    val connectedCount = participants.count { it.isActivelyConnected }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)
    ) {
        if (session != null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = session.sessionName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "ID #${session.sessionId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = FormatUtils.formatDateTime(session.createdAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
            }
        }

        item {
            Text(
                text = "Participants ($connectedCount)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
            )
        }

        items(
            items = visibleParticipants,
            key = { "${it.nodeId}_${it.endpointId}" }
        ) { participant ->
            ParticipantRow(participant = participant)
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )
        }
    }
}

@Composable
private fun ParticipantRow(participant: Participant) {
    val isDark = isSystemInDarkTheme()
    val onlineColor = if (isDark) StatusOnlineGreenDark else StatusOnlineGreen
    val warningColor = if (isDark) StatusWarningAmberDark else StatusWarningAmber

    val (statusDotColor, statusLabel) = when (participant.status) {
        ParticipantConnectionStatus.CONNECTED -> onlineColor to "Connected"
        ParticipantConnectionStatus.RECONNECTING -> warningColor to "Reconnecting"
        ParticipantConnectionStatus.CONNECTING -> warningColor to "Connecting"
        ParticipantConnectionStatus.DISCONNECTED -> MaterialTheme.colorScheme.error to "Disconnected"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ParticipantAvatar(
            nickname = participant.nickname,
            nodeId = participant.nodeId,
            size = 42.dp
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = participant.nickname,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (participant.isSelf) {
                    Text(
                        text = "You",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (participant.isHost) {
                    Text(
                        text = "Host",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
