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
import io.nekohasekai.libbox.AutoRedirectHandlerRef
import io.nekohasekai.libbox.AutoRedirectSession
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceTypeOther
import io.nekohasekai.libbox.InterfaceUpdateListenerRef
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListenerRef
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.newCommandServer
import io.nekohasekai.libbox.setup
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

        @Volatile var state: TunnelState = TunnelState.DISCONNECTED
            private set
        @Volatile var failureMessage: String? = null
            private set
        @Volatile var activeLabel: String? = null
            private set
        var listener: ((TunnelState) -> Unit)? = null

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
        if (hosts.isNullOrEmpty()) {
            worker.execute { shutdown() }
            return START_NOT_STICKY
        }
        val credentials = TunnelCredentials(
            username = intent.getStringExtra(EXTRA_USERNAME).orEmpty(),
            password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty(),
        )
        activeLabel = intent.getStringExtra(EXTRA_LABEL)
        showForegroundNotification()
        worker.execute {
            try {
                publish(TunnelState.CONNECTING)
                ensureEngine()
                val config = buildTunnelConfig(hosts.toList(), credentials)
                commandServer!!.startOrReloadService(config.toString(), OverrideOptions(false, emptyList(), emptyList()))
                publish(TunnelState.CONNECTED)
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
        setup(
            SetupOptions(
                basePath = filesDir.path,
                workingPath = filesDir.path,
                tempPath = cacheDir.path,
                fixAndroidStack = false,
                commandServerListenPort = 0,
                commandServerSecret = "",
                logMaxLines = 3000,
                debug = false,
                crashReportSource = "WindBroFA",
                appVersion = "100",
                appMarketingVersion = "1.0.0",
                oomKillerEnabled = false,
                oomKillerDisabled = false,
                oomMemoryLimit = 0L,
                powerReportEnabled = false,
                platformMetadata = "",
            ),
        )
        commandServer = checkNotNull(newCommandServer(this, this)).also { it.start() }
    }

    private fun shutdown() {
        runCatching { commandServer?.closeService() }
        runCatching { commandServer?.goClose() }
        commandServer = null
        runCatching { tunDescriptor?.close() }
        tunDescriptor = null
        activeLabel = null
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
            .setMtu(options.mtu)
        for (address in options.inet4Address + options.inet6Address) {
            builder.addAddress(address.address, address.prefix)
        }
        for (dnsServer in options.dnsServerAddress) builder.addDnsServer(dnsServer)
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

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) {
                val name = properties.interfaceName ?: return
                val index = JavaNetworkInterface.getByName(name)?.index ?: return
                listener?.updateDefaultInterface(name, index, false, false)
            }

            override fun onLost(network: Network) {
                listener?.updateDefaultInterface("", -1, false, false)
            }
        }
        connectivityManager.registerDefaultNetworkCallback(callback)
        networkCallback = callback
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        networkCallback?.let { runCatching { connectivityManager.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    override fun getInterfaces(): List<io.nekohasekai.libbox.NetworkInterface> =
        JavaNetworkInterface.getNetworkInterfaces().toList().map { javaInterface ->
            io.nekohasekai.libbox.NetworkInterface(
                index = javaInterface.index,
                mtu = runCatching { javaInterface.mtu }.getOrDefault(1500),
                name = javaInterface.name,
                addresses = javaInterface.interfaceAddresses.map { address ->
                    val host = address.address.hostAddress.orEmpty().substringBefore('%')
                    "$host/${address.networkPrefixLength}"
                },
                flags = if (javaInterface.isUp) IFF_UP or IFF_RUNNING else 0,
                type = InterfaceTypeOther,
                dnsServer = emptyList(),
                dnsSearchDomain = emptyList(),
                gateway = emptyList(),
                metered = false,
            )
        }

    // Platform features this app does not use.
    private fun unsupported(): Nothing = throw UnsupportedOperationException()
    override fun localDNSTransport(): LocalDNSTransport? = null
    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner = unsupported()
    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun readWIFIState(): WIFIState = WIFIState("", "")
    override fun clearDNSCache() {}
    override fun startNeighborMonitor(listener: NeighborUpdateListenerRef?) {}
    override fun closeNeighborMonitor(listener: NeighborUpdateListenerRef?) {}
    override fun registerMyInterface(name: String) {}
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell() { unsupported() }
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: List<String>,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession = unsupported()
    override fun lookupUser(username: String): PlatformUser = unsupported()
    override fun lookupSFTPServer(): String = unsupported()
    override fun readSystemSSHHostKey(): String = unsupported()
    override fun deviceHostname(): String = ""
    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions): BridgeSession = unsupported()
    override fun usePlatformAutoRedirect(): Boolean = false
    override fun createAutoRedirect(options: ByteArray, handler: AutoRedirectHandlerRef?): AutoRedirectSession = unsupported()
    override fun connectSSHAgent(): Int = unsupported()

    // Command server callbacks.
    override fun serviceStop() {
        worker.execute { shutdown() }
    }
    override fun serviceReload() {}
    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus(false, false)
    override fun setSystemProxyEnabled(enabled: Boolean) {}
    override fun triggerNativeCrash() {}
    override fun writeDebugMessage(message: String) {
        Log.d(TAG, message)
    }

    private companion object {
        const val TAG = "WindBroFA"
        const val CHANNEL_ID = "windbro_tunnel"
        const val NOTIFICATION_ID = 1
        const val IFF_UP = 1
        const val IFF_RUNNING = 64
    }
}
