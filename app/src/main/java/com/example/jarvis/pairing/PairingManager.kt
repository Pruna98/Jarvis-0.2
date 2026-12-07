
package com.example.jarvis.pairing

import android.content.Context
import com.google.android.gms.common.api.Status
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.android.gms.tasks.Task
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

class PairingManager(context: Context) {

    interface Listener {
        fun onDeviceDiscovered(endpointId: String, deviceName: String)
        fun onConnectionRequested(
            endpointId: String,
            deviceName: String,
            authenticationToken: String
        )
        fun onDeviceConnected(endpointId: String, deviceName: String)
        fun onDeviceDisconnected(endpointId: String)
        fun onMessageReceived(endpointId: String, message: String)
        fun onConnectionFailed(endpointId: String, error: String)
    }

    private val client: ConnectionsClient =
        Nearby.getConnectionsClient(context.applicationContext)

    private val serviceId = context.applicationContext.packageName

    private val discoveredDevices =
        ConcurrentHashMap<String, String>()

    private val connectedDevices =
        ConcurrentHashMap<String, String>()

    private val pendingConnections =
        ConcurrentHashMap<String, String>()

    @Volatile
    private var listener: Listener? = null

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(
            endpointId: String,
            info: DiscoveredEndpointInfo
        ) {
            discoveredDevices[endpointId] = info.endpointName
            listener?.onDeviceDiscovered(endpointId, info.endpointName)
        }

        override fun onEndpointLost(endpointId: String) {
            discoveredDevices.remove(endpointId)
        }
    }

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {

        override fun onConnectionInitiated(
            endpointId: String,
            connectionInfo: ConnectionInfo
        ) {
            pendingConnections[endpointId] = connectionInfo.endpointName

            listener?.onConnectionRequested(
                endpointId,
                connectionInfo.endpointName,
                connectionInfo.authenticationDigits
            )
        }

        override fun onConnectionResult(
            endpointId: String,
            resolution: ConnectionResolution
        ) {
            if (resolution.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                val name = pendingConnections[endpointId]
                    ?: discoveredDevices[endpointId]
                    ?: "Jarvis device"

                connectedDevices[endpointId] = name
                pendingConnections.remove(endpointId)

                listener?.onDeviceConnected(endpointId, name)
            } else {
                val error = resolution.status.statusMessage
                    ?: "Connection failed: ${resolution.status.statusCode}"

                pendingConnections.remove(endpointId)
                connectedDevices.remove(endpointId)

                listener?.onConnectionFailed(endpointId, error)
            }
        }

        override fun onDisconnected(endpointId: String) {
            connectedDevices.remove(endpointId)
            pendingConnections.remove(endpointId)

            listener?.onDeviceDisconnected(endpointId)
        }
    }

    private val payloadCallback = object : PayloadCallback() {

        override fun onPayloadReceived(
            endpointId: String,
            payload: Payload
        ) {
            if (payload.type != Payload.Type.BYTES) return

            val bytes = payload.asBytes() ?: return
            val message = String(bytes, StandardCharsets.UTF_8)

            listener?.onMessageReceived(endpointId, message)
        }

        override fun onPayloadTransferUpdate(
            endpointId: String,
            update: PayloadTransferUpdate
        ) {
            // Передача небольших текстовых сообщений.
        }
    }

    fun startAdvertising(deviceName: String): Task<Void> {
        return client.startAdvertising(
            deviceName,
            serviceId,
            lifecycleCallback,
            com.google.android.gms.nearby.connection.AdvertisingOptions.Builder()
                .setStrategy(Strategy.P2P_POINT_TO_POINT)
                .build()
        )
    }

    fun startDiscovery(): Task<Void> {
        return client.startDiscovery(
            serviceId,
            discoveryCallback,
            com.google.android.gms.nearby.connection.DiscoveryOptions.Builder()
                .setStrategy(Strategy.P2P_POINT_TO_POINT)
                .build()
        )
    }

    fun requestConnection(
        endpointId: String,
        localDeviceName: String
    ): Task<Void> {
        return client.requestConnection(
            localDeviceName,
            endpointId,
            lifecycleCallback
        )
    }

    fun approveConnection(endpointId: String): Task<Void> {
        return client.acceptConnection(
            endpointId,
            payloadCallback
        )
    }

    fun rejectConnection(endpointId: String): Task<Void> {
        pendingConnections.remove(endpointId)
        return client.rejectConnection(endpointId)
    }

    fun sendToDevice(
        endpointId: String,
        message: String
    ): Task<Void> {
        require(message.length <= 100_000) {
            "Message is too large"
        }

        val payload = Payload.fromBytes(
            message.toByteArray(StandardCharsets.UTF_8)
        )

        return client.sendPayload(endpointId, payload)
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
        connectedDevices.clear()
        pendingConnections.clear()
    }
}
