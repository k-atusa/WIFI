package com.d3vle0.wifi.service

interface SessionServiceController {
    fun ensureForegroundSessionRunning(sessionName: String, statusText: String)
    fun updateSessionNotification(sessionName: String, statusText: String)
    fun notifyFileReceived(senderNickname: String, fileName: String, sessionId: String)
    fun notifyIncomingFileOffer(senderNickname: String, fileName: String, sizeLabel: String)
    fun stopForegroundSession()
}
