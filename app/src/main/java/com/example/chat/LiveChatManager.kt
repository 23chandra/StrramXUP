package com.example.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.TimeUnit

data class LiveChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val platform: String,
    val author: String,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isHost: Boolean = false
)

enum class ChatConnectionState {
    DISCONNECTED, CONNECTING, CONNECTED, ERROR
}

/**
 * Connects to live Twitch IRC WebSocket (`wss://irc-ws.chat.twitch.tv:443`) for real
 * incoming viewer chat and supports studio host messages & comment pinning.
 */
class LiveChatManager {
    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val _messages = MutableStateFlow<List<LiveChatMessage>>(emptyList())
    val messages: StateFlow<List<LiveChatMessage>> = _messages.asStateFlow()

    private val _pinnedMessage = MutableStateFlow<LiveChatMessage?>(null)
    val pinnedMessage: StateFlow<LiveChatMessage?> = _pinnedMessage.asStateFlow()

    private val _viewerCount = MutableStateFlow(0)
    val viewerCount: StateFlow<Int> = _viewerCount.asStateFlow()

    private val _connectionState = MutableStateFlow(ChatConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ChatConnectionState> = _connectionState.asStateFlow()

    private val _connectedChannel = MutableStateFlow("")
    val connectedChannel: StateFlow<String> = _connectedChannel.asStateFlow()

    private var webSocket: WebSocket? = null

    fun connectTwitchChannel(channelName: String) {
        val clean = channelName.trim().lowercase().removePrefix("#").filter { it.isLetterOrDigit() || it == '_' }
        if (clean.isEmpty()) return
        disconnect()
        _connectedChannel.value = clean
        _connectionState.value = ChatConnectionState.CONNECTING

        val request = Request.Builder()
            .url("wss://irc-ws.chat.twitch.tv:443")
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val anonNick = "justinfan${(10000..99999).random()}"
                webSocket.send("CAP REQ :twitch.tv/tags twitch.tv/commands")
                webSocket.send("PASS SCHMOOPIIE")
                webSocket.send("NICK $anonNick")
                webSocket.send("JOIN #$clean")
                _connectionState.value = ChatConnectionState.CONNECTED
                appendMessage(
                    LiveChatMessage(
                        platform = "TWITCH",
                        author = "StreamXUP",
                        text = "Connected to #$clean live chat",
                        isHost = true
                    )
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                for (line in text.split("\r\n")) {
                    if (line.isBlank()) continue
                    if (line.startsWith("PING")) {
                        webSocket.send("PONG :tmi.twitch.tv")
                        continue
                    }
                    parseTwitchIrcLine(line)?.let { msg ->
                        appendMessage(msg)
                        _viewerCount.value = (_viewerCount.value + 1).coerceAtLeast(1)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connectionState.value = ChatConnectionState.ERROR
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connectionState.value = ChatConnectionState.DISCONNECTED
            }
        })
    }

    fun postStudioMessage(author: String, text: String, platform: String = "STUDIO") {
        val clean = text.trim()
        if (clean.isEmpty()) return
        appendMessage(
            LiveChatMessage(
                platform = platform,
                author = author.ifBlank { "Host" },
                text = clean,
                isHost = true
            )
        )
    }

    fun pinMessage(message: LiveChatMessage?) {
        _pinnedMessage.value = if (_pinnedMessage.value?.id == message?.id) null else message
    }

    fun updateViewerCount(count: Int) {
        _viewerCount.value = count.coerceAtLeast(0)
    }

    fun disconnect() {
        webSocket?.close(1000, "Studio disconnect")
        webSocket = null
        _connectionState.value = ChatConnectionState.DISCONNECTED
    }

    private fun appendMessage(msg: LiveChatMessage) {
        _messages.value = (_messages.value + msg).takeLast(120)
    }

    private fun parseTwitchIrcLine(line: String): LiveChatMessage? {
        if (!line.contains(" PRIVMSG #")) return null
        val displayName = Regex("display-name=([^; ]+)").find(line)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotBlank() }
            ?: Regex(":([^!]+)![^ ]+ PRIVMSG").find(line)?.groupValues?.getOrNull(1)
            ?: "Viewer"
        val bodyIdx = line.indexOf(" PRIVMSG #")
        if (bodyIdx < 0) return null
        val colonIdx = line.indexOf(" :", bodyIdx)
        if (colonIdx < 0) return null
        val messageText = line.substring(colonIdx + 2).trim()
        if (messageText.isEmpty()) return null
        return LiveChatMessage(
            platform = "TWITCH",
            author = displayName,
            text = messageText
        )
    }
}
