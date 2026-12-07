package com.desertcomm.p2p

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.torproject.jni.TorService

object EmbeddedTorManager {
    private val _status = MutableStateFlow("OFF")
    val status: StateFlow<String> = _status.asStateFlow()

    @Volatile
    var socksPort: Int = 9050
        private set

    private val torNoLeakDns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> =
            listOf(java.net.InetAddress.getByAddress(hostname, byteArrayOf(0, 0, 0, 0)))
    }

    fun applyTorNoLeakSocks(
        builder: okhttp3.OkHttpClient.Builder,
        port: Int
    ): okhttp3.OkHttpClient.Builder {
        val socksProxy =
            java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress("127.0.0.1", port))
        val sf = object : javax.net.SocketFactory() {
            private fun unresolvedSocket(): java.net.Socket = object : java.net.Socket(socksProxy) {
                override fun connect(endpoint: java.net.SocketAddress?, timeout: Int) {
                    val target = if (endpoint is java.net.InetSocketAddress) {
                        java.net.InetSocketAddress.createUnresolved(
                            endpoint.hostString,
                            endpoint.port
                        )
                    } else endpoint
                    super.connect(target, timeout)
                }
            }

            override fun createSocket(): java.net.Socket = unresolvedSocket()
            override fun createSocket(host: String, p: Int): java.net.Socket =
                unresolvedSocket().apply {
                    connect(java.net.InetSocketAddress.createUnresolved(host, p))
                }

            override fun createSocket(
                host: String,
                p: Int,
                localHost: java.net.InetAddress,
                localPort: Int
            ): java.net.Socket = createSocket(host, p)

            override fun createSocket(host: java.net.InetAddress, p: Int): java.net.Socket =
                createSocket(host.hostName, p)

            override fun createSocket(
                address: java.net.InetAddress,
                p: Int,
                localAddress: java.net.InetAddress,
                localPort: Int
            ): java.net.Socket = createSocket(address.hostName, p)
        }
        return builder.proxy(java.net.Proxy.NO_PROXY).dns(torNoLeakDns).socketFactory(sf)
    }

    private var bound = false
    private var torService: TorService? = null
    private var receiverRegistered = false
    private var onReadyCallback: ((Int) -> Unit)? = null

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val st = intent?.getStringExtra(TorService.EXTRA_STATUS) ?: return
            _status.value = st
            if (st == TorService.STATUS_ON) {
                val p = runCatching { torService?.socksPort ?: 9050 }.getOrDefault(9050)
                if (p > 0) socksPort = p
                onReadyCallback?.invoke(socksPort)
            }
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val svc = (service as? TorService.LocalBinder)?.service
            torService = svc
            bound = true
            val p = runCatching { svc?.socksPort ?: 9050 }.getOrDefault(9050)
            if (p > 0) socksPort = p
            if (_status.value == TorService.STATUS_ON) {
                onReadyCallback?.invoke(socksPort)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
            torService = null
            _status.value = "OFF"
        }
    }

    fun start(context: Context, onReady: (Int) -> Unit) {
        val appCtx = context.applicationContext
        onReadyCallback = onReady
        if (bound && _status.value == TorService.STATUS_ON) {
            onReady(socksPort); return
        }
        _status.value = TorService.STATUS_STARTING
        if (!receiverRegistered) {
            val filter = IntentFilter(TorService.ACTION_STATUS)
            androidx.core.content.ContextCompat.registerReceiver(
                appCtx,
                statusReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        if (!bound) {
            runCatching {
                appCtx.bindService(
                    Intent(appCtx, TorService::class.java),
                    conn,
                    Context.BIND_AUTO_CREATE
                )
            }
        } else if (_status.value == TorService.STATUS_ON) {
            onReady(socksPort)
        }
    }

    fun stop(context: Context) {
        val appCtx = context.applicationContext
        onReadyCallback = null
        if (bound) {
            runCatching { appCtx.unbindService(conn) }
            bound = false
        }
        if (receiverRegistered) {
            runCatching { appCtx.unregisterReceiver(statusReceiver) }; receiverRegistered = false
        }
        torService = null
        _status.value = "OFF"
    }
}
