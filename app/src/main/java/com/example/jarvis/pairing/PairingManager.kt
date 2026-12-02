
package com.example.jarvis.pairing

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionOptions
import com.google.android.gms.nearby.connection.ConnectionType
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.android.gms.tasks.Task
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

class PairingManager(
    context: Context
) {

    interface Listener {
        fun onDeviceDiscovered(
            endpointId: String,
            deviceName: String
        )

        fun onConnectionRequested(
            endpointId: String,
            deviceName: String,
            authenticationToken: String
        )

        fun onDeviceConnected(
            endpointId: String,
            deviceName: String
        )

        fun onDeviceDisconnected(
            endpointId: String
        )

        fun onMessageReceived(
            endpointId: String,
            message: String
        )

        fun onConnectionFailed(
            endpointId: String,
            error: String
        )
    }

    companion object {
        private const val SERVICE_ID = "com.example.jarvis.nearby"
        private const val MAX_MESSAGE_LENGTH = 16_000
    }

    private val client: ConnectionsClient =
        Nearby.getConnectionsClient(context.applicationContext)

    private val strategy = Strategy.P2P_CLUSTER

    @Volatile
    private var listener: Listener? = null

    private val discoveredDevices =
        ConcurrentHashMap<String, String>()

    private val pendingConnections =
        ConcurrentHashMap<String, String>()

    private val connectedDevices =
        ConcurrentHashMap<String, String>()

    private val payloadCallback = object : PayloadCallback() {

        override fun onPayloadReceived(
            endpointId: String,
            payload: Payload
        ) {
            if (!connectedDevices.containsKey(endpointId)) return

            if (payload.type != Payload.Type.BYTES) return

            val bytes = payload.asBytes() ?: return

            if (bytes.size > MAX_MESSAGE_LENGTH) return

            val message = String(
                bytes,
                StandardCharsets.UTF_8
            )

            if (message.isBlank()) return

            listener?.onMessageReceived(
                endpointId,
                message
            )
        }

        override fun onPayloadTransferUpdate(
            endpointId: String,
            update: PayloadTransferUpdate
        ) {
            // Здесь можно добавить отображение прогресса передачи.
        }
    }

    private val lifecycleCallback =
        object : ConnectionLifecycleCallback() {

            override fun onConnectionInitiated(
                endpointId: String,
                connectionInfo: ConnectionInfo
            ) {
                pendingConnections[endpointId] =
                    connectionInfo.endpointName

                listener?.onConnectionRequested(
                    endpointId,
                    connectionInfo.endpointName,
                    connectionInfo.authenticationToken
                )

                // Автоматического принятия соединения нет.
                // Пользователь должен вызвать approveConnection().
            }

            override fun onConnectionResult(
                endpointId: String,
                resolution: ConnectionResolution
            ) {
                pendingConnections.remove(endpointId)

                if (resolution.status.isSuccess) {
                    val deviceName =
                        discoveredDevices[endpointId]
                            ?: "Jarvis Device"

                    connectedDevices[endpointId] = deviceName

                    listener?.onDeviceConnected(
                        endpointId,
                        deviceName
                    )
                } else {
                    listener?.onConnectionFailed(
                        endpointId,
                        "Подключение не установлено: ${resolution.status.statusCode}"
                    )
                }
            }

            override fun onDisconnected(endpointId: String) {
                connectedDevices.remove(endpointId)
                pendingConnections.remove(endpointId)

                listener?.onDeviceDisconnected(endpointId)
            }
        }

    private val discoveryCallback =
        object : EndpointDiscoveryCallback() {

            override fun onEndpointFound(
                endpointId: String,
                info: DiscoveredEndpointInfo
            ) {
                discoveredDevices[endpointId] = info.endpointName

                listener?.onDeviceDiscovered(
                    endpointId,
                    info.endpointName
                )
            }

            override fun onEndpointLost(endpointId: String) {
                discoveredDevices.remove(endpointId)
            }
        }

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun startAdvertising(
        deviceName: String
    ): Task<Void> {

        require(deviceName.isNotBlank()) {
            "Имя устройства не может быть пустым"
        }

        val options = AdvertisingOptions.Builder()
            .setStrategy(strategy)
            .build()

        return client.startAdvertising(
            deviceName.take(100),
            SERVICE_ID,
            lifecycleCallback,
            options
        )
    }

    fun startDiscovery(): Task<Void> {

        val options = com.google.android.gms.nearby.connection.DiscoveryOptions.Builder()
            .setStrategy(strategy)
            .build()

        return client.startDiscovery(
            SERVICE_ID,
            discoveryCallback,
            options
        )
    }

    fun requestConnection(
        endpointId: String,
        localDeviceName: String
    ): Task<Void> {

        require(endpointId.isNotBlank()) {
            "Не указан идентификатор устройства"
        }

        require(discoveredDevices.containsKey(endpointId)) {
            "Устройство не найдено"
        }

        return client.requestConnection(
            localDeviceName.take(100),
            endpointId,
            lifecycleCallback
        )
    }

    fun approveConnection(
        endpointId: String
    ): Task<Void> {

        require(pendingConnections.containsKey(endpointId)) {
            "Нет ожидающего запроса подключения"
        }

        return client.acceptConnection(
            endpointId,
            payloadCallback
        )
    }

    fun rejectConnection(
        endpointId: String
    ): Task<Void> {

        pendingConnections.remove(endpointId)

        return client.rejectConnection(endpointId)
    }

    fun sendToDevice(
        endpointId: String,
        message: String
    ): Task<Void> {

        require(connectedDevices.containsKey(endpointId)) {
            "Устройство не подключено"
        }

        require(message.isNotBlank()) {
            "Сообщение пустое"
        }

        val bytes = message.toByteArray(
            StandardCharsets.UTF_8
        )

        require(bytes.size <= MAX_MESSAGE_LENGTH) {
            "Сообщение слишком большое"
        }

        return client.sendPayload(
            endpointId,
            Payload.fromBytes(bytes)
        )
    }

    fun getConnectedDevices(): Map<String, String> {
        return connectedDevices.toMap()
    }

    fun getDiscoveredDevices(): Map<String, String> {
        return discoveredDevices.toMap()
    }

    fun disconnect(endpointId: String) {
        client.disconnectFromEndpoint(endpointId)
        connectedDevices.remove(endpointId)
        pendingConnections.remove(endpointId)
    }

    fun stop() {
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()

        discoveredDevices.clear()
        pendingConnections.clear()
        connectedDevices.clear()
    }
}
