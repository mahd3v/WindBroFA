package com.windbro.fa

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.net.NetworkInterface as JavaNetworkInterface
import java.util.concurrent.Executors

enum class TunnelState { DISCONNECTED, CONNECTING, CONNECTED, FAILED }

/**
 * Android VPN service that hosts the sing-box engine (libbox).
 * Starting it with host/credential extras connects; starting it with no
 * extras disconnects. The app itself is excluded from the tunnel so account
 * API calls and server pings always use the real connection.
 */
class WindTunnelService : VpnService(), PlatformInterface, CommandServerHandler {

    companion object {
        const val EXTRA_HOSTS = "hosts"
        const val EXTRA_USERNAME = "username"
        const val EXTRA_PASSWORD = "password"
        const val EXTRA_LABEL = "label"
        const val EXTRA_CONFIG = "config"
        const val EXTRA_PROTOCOL = "protocol"
        const val EXTRA_PORT = "port"
        const val EXTRA_HOST = "host"
        private const val TAG = "WindBroFA"
        private const val CHANNEL_ID = "windbro_tunnel"
        private const val NOTIFICATION_ID = 1
        private const val IFF_UP = 1
        private const val IFF_RUNNING = 64

        @Volatile var state: TunnelState = TunnelState.DISCONNECTED
            private set
        @Volatile var failureMessage: String? = null
            private set
        @Volatile var activeLabel: String? = null
            private set
        @Volatile var activeHost: String? = null
            private set
        @Volatile var activeProtocol: String = "HTTPS/TLS"
            private set
        @Volatile var activePort: Int = 443
            private set
        var listener: ((TunnelState) -> Unit)? = null
        /** True once the engine started; CONNECTED is published only after
         *  MainActivity verifies real traffic through the tunnel. */
        @Volatile var engineReady: Boolean = false
            private set

        fun markVerified() = publish(TunnelState.CONNECTED)
        fun markFailed(message: String) = publish(TunnelState.FAILED, message)

        private fun publish(newState: TunnelState, failure: String? = null) {
            state = newState
            failureMessage = failure
            listener?.invoke(newState)
        }
    }

    private val worker = Executors.newSingleThreadExecutor()
    private var commandServer: CommandServer? = null
    private var tunDescriptor: ParcelFileDescriptor? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val connectivityManager: ConnectivityManager
        get() = getSystemService(ConnectivityManager::class.java)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val hosts = intent?.getStringArrayExtra(EXTRA_HOSTS)
        val configJson = intent?.getStringExtra(EXTRA_CONFIG).orEmpty()
        if (configJson.isEmpty() && hosts.isNullOrEmpty()) {
            worker.execute { shutdown() }
            return START_NOT_STICKY
        }
        val credentials = TunnelCredentials(
            username = intent?.getStringExtra(EXTRA_USERNAME).orEmpty(),
            password = intent?.getStringExtra(EXTRA_PASSWORD).orEmpty(),
        )
        activeLabel = intent?.getStringExtra(EXTRA_LABEL)
        activeProtocol = intent?.getStringExtra(EXTRA_PROTOCOL) ?: "HTTPS/TLS"
        activePort = intent?.getIntExtra(EXTRA_PORT, 443) ?: 443
        activeHost = intent?.getStringExtra(EXTRA_HOST) ?: hosts?.firstOrNull()
        showForegroundNotification()
        worker.execute {
            try {
                publish(TunnelState.CONNECTING)
                ensureEngine()
                val config = if (configJson.isNotEmpty()) {
                    org.json.JSONObject(configJson)
                } else {
                    buildTunnelConfig(hosts!!.toList(), credentials)
                }
                engineReady = false
                commandServer!!.startOrReloadService(config.toString(), OverrideOptions())
                engineReady = true
            } catch (e: Exception) {
                Log.e(TAG, "connect failed", e)
                shutdown()
                publish(TunnelState.FAILED, e.message ?: "اتصال برقرار نشد")
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        worker.execute { shutdown() }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun ensureEngine() {
        if (commandServer != null) return
        Libbox.setup(
            SetupOptions().apply {
                basePath = filesDir.path
                workingPath = filesDir.path
                tempPath = cacheDir.path
            },
        )
        commandServer = Libbox.newCommandServer(this, this).also { it.start() }
    }

    private fun shutdown() {
        engineReady = false
        runCatching { commandServer?.closeService() }
        runCatching { commandServer?.close() }
        commandServer = null
        runCatching { tunDescriptor?.close() }
        tunDescriptor = null
        activeLabel = null
        activeHost = null
        if (state != TunnelState.FAILED) publish(TunnelState.DISCONNECTED)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun showForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "اتصال ویندبرو", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("ویندبرو در حال اجراست")
            .setContentText(activeLabel ?: "")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    // ---- libbox platform bridge ----

    override fun openTun(options: TunOptions): Int {
        val builder = Builder()
            .setSession("ویندبرو")
            .setMtu(options.getMTU())
        for (addresses in listOf(options.getInet4Address(), options.getInet6Address())) {
            while (addresses.hasNext()) {
                val address = addresses.next()
                builder.addAddress(address.address(), address.prefix())
            }
        }
        val dnsServers = options.getDNSServerAddress()
        while (dnsServers.hasNext()) builder.addDnsServer(dnsServers.next())
        builder.addRoute("0.0.0.0", 0)
        builder.addRoute("::", 0)
        builder.addDisallowedApplication(packageName)
        tunDescriptor = builder.establish()
            ?: throw IllegalStateException("مجوز VPN داده نشد")
        return tunDescriptor!!.fd
    }

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        check(protect(fd)) { "protect() failed" }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) {
                val name = properties.interfaceName ?: return
                val index = JavaNetworkInterface.getByName(name)?.index ?: return
                listener.updateDefaultInterface(name, index, false, false)
            }

            override fun onLost(network: Network) {
                listener.updateDefaultInterface("", -1, false, false)
            }
        }
        connectivityManager.registerDefaultNetworkCallback(callback)
        networkCallback = callback
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        networkCallback?.let { runCatching { connectivityManager.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val interfaces = JavaNetworkInterface.getNetworkInterfaces().toList().map { javaInterface ->
            io.nekohasekai.libbox.NetworkInterface().apply {
                index = javaInterface.index
                name = javaInterface.name
                mtu = runCatching { javaInterface.mtu }.getOrDefault(1500)
                addresses = stringIterator(
                    javaInterface.interfaceAddresses.map { address ->
                        val host = address.address.hostAddress.orEmpty().substringBefore('%')
                        "$host/${address.networkPrefixLength}"
                    },
                )
                flags = if (javaInterface.isUp) IFF_UP or IFF_RUNNING else 0
                type = Libbox.InterfaceTypeOther
                dnsServer = stringIterator(emptyList())
                gateway = stringIterator(emptyList())
            }
        }.iterator()
        return object : NetworkInterfaceIterator {
            override fun hasNext(): Boolean = interfaces.hasNext()
            override fun next(): io.nekohasekai.libbox.NetworkInterface = interfaces.next()
        }
    }

    private fun stringIterator(values: List<String>): StringIterator = object : StringIterator {
        private var position = 0
        override fun len(): Int = values.size
        override fun hasNext(): Boolean = position < values.size
        override fun next(): String = values[position++]
    }

    // Platform features this app does not use.
    private fun unsupported(): Nothing = throw UnsupportedOperationException()
    override fun localDNSTransport(): LocalDNSTransport? = null
    override fun findConnectionOwner(
        protocol: Int,
        sourceAddress: String?,
        sourcePort: Int,
        destinationAddress: String?,
        destinationPort: Int,
    ): ConnectionOwner = unsupported()
    override fun underNetworkExtension(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun readWIFIState(): WIFIState? = null
    override fun clearDNSCache() {}
    override fun sendNotification(notification: io.nekohasekai.libbox.Notification?) {}
    override fun cancelNotification(identifier: String?, typeID: Int) {}
    override fun startNeighborMonitor(listener: NeighborUpdateListener?) {}
    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) {}
    override fun registerMyInterface(name: String?) {}
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell() { unsupported() }
    override fun openShellSession(
        user: PlatformUser?,
        command: String?,
        environment: StringIterator?,
        term: String?,
        rows: Int,
        columns: Int,
    ): ShellSession = unsupported()
    override fun lookupUser(username: String?): PlatformUser = unsupported()
    override fun lookupSFTPServer(): String = unsupported()
    override fun readSystemSSHHostKey(): String = unsupported()
    override fun tailscaleHostname(): String = ""
    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions?): BridgeSession = unsupported()
    override fun connectSSHAgent(): Int = unsupported()

    // Command server callbacks.
    override fun serviceStop() {
        worker.execute { shutdown() }
    }
    override fun serviceReload() {}
    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus()
    override fun setSystemProxyEnabled(enabled: Boolean) {}
    override fun triggerNativeCrash() {}
    override fun writeDebugMessage(message: String?) {
        Log.d(TAG, message ?: "")
    }

}
