package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.chat.ChatConnectionState
import com.example.chat.LiveChatMessage
import com.example.data.GuestRoom
import com.example.data.GuestRoomStatus
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.ThermalAmber

@Composable
fun LiveChatAndGuestPanel(
    twitchChannel: String,
    chatState: ChatConnectionState,
    messages: List<LiveChatMessage>,
    pinnedMessage: LiveChatMessage?,
    viewerCount: Int,
    guestRooms: List<GuestRoom>,
    onConnectTwitch: (String) -> Unit,
    onDisconnectChat: () -> Unit,
    onSendMessage: (String) -> Unit,
    onPinMessage: (LiveChatMessage) -> Unit,
    onCreateGuestRoom: () -> Unit,
    onJoinGuestRoom: (String) -> Unit,
    onUpdateGuestControls: (GuestRoom, GuestRoomStatus, Boolean, Boolean) -> Unit
) {
    var channelInput by remember(twitchChannel) { mutableStateOf(twitchChannel) }
    var messageInput by remember { mutableStateOf("") }
    var joinCodeInput by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Twitch Live Chat Connector & Viewer Count
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Live Chat & Comment Pinning", style = MaterialTheme.typography.titleMedium)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.Visibility, contentDescription = "Viewers", modifier = Modifier.size(16.dp))
                            Text("$viewerCount", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = channelInput,
                        onValueChange = { channelInput = it },
                        label = { Text("Twitch Channel (live IRC)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    if (chatState == ChatConnectionState.CONNECTED) {
                        OutlinedButton(onClick = onDisconnectChat, modifier = Modifier.height(48.dp)) {
                            Text("Disconnect")
                        }
                    } else {
                        Button(
                            onClick = { onConnectTwitch(channelInput) },
                            enabled = channelInput.isNotBlank(),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Connect")
                        }
                    }
                }

                val statusColor = when (chatState) {
                    ChatConnectionState.CONNECTED -> SignalEmerald
                    ChatConnectionState.CONNECTING -> ThermalAmber
                    ChatConnectionState.ERROR -> BroadcastCrimson
                    ChatConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = "Chat Status: ${chatState.name}",
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor
                )

                // Chat Messages List
                if (messages.isEmpty()) {
                    Text(
                        "Connect a Twitch channel or send a studio announcement below. Tap the pin icon on any message to feature it live on your stream.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        messages.takeLast(12).forEach { msg ->
                            val isPinned = pinnedMessage?.id == msg.id
                            Surface(
                                color = if (isPinned) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${msg.platform} • ${msg.author}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(msg.text, style = MaterialTheme.typography.bodySmall)
                                    }
                                    IconButton(onClick = { onPinMessage(msg) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.PushPin,
                                            contentDescription = "Pin comment to stream",
                                            tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = messageInput,
                        onValueChange = { messageInput = it },
                        label = { Text("Send studio chat / pin note") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            onSendMessage(messageInput)
                            messageInput = ""
                        },
                        enabled = messageInput.isNotBlank()
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send chat")
                    }
                }
            }
        }

        // Remote Guest Streaming Coordinator
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Remote Guest Streaming", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Host co-stream rooms synced via Firestore",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = onCreateGuestRoom, modifier = Modifier.height(48.dp)) {
                        Icon(Icons.Outlined.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Host Room")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = joinCodeInput,
                        onValueChange = { joinCodeInput = it.uppercase() },
                        label = { Text("Join Room Code (e.g. SX7K2P)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onJoinGuestRoom(joinCodeInput)
                            joinCodeInput = ""
                        },
                        enabled = joinCodeInput.trim().length >= 4,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Join")
                    }
                }

                guestRooms.filter { it.statusEnum() != GuestRoomStatus.ENDED }.forEach { room ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Room ${room.roomCode} • ${room.status}", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = if (room.guestName != null) "Guest: ${room.guestName}" else "Share code ${room.roomCode} with guest",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = {
                                    onUpdateGuestControls(room, room.statusEnum(), !room.guestAudioMuted, room.guestVideoEnabled)
                                }) {
                                    Icon(
                                        if (room.guestAudioMuted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                                        contentDescription = "Toggle guest audio"
                                    )
                                }
                                IconButton(onClick = {
                                    onUpdateGuestControls(room, room.statusEnum(), room.guestAudioMuted, !room.guestVideoEnabled)
                                }) {
                                    Icon(
                                        if (room.guestVideoEnabled) Icons.Outlined.Videocam else Icons.Outlined.VideocamOff,
                                        contentDescription = "Toggle guest video"
                                    )
                                }
                                TextButton(onClick = {
                                    onUpdateGuestControls(room, GuestRoomStatus.ENDED, room.guestAudioMuted, room.guestVideoEnabled)
                                }) {
                                    Text("End", color = BroadcastCrimson)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
