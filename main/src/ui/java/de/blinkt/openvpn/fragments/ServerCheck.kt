package de.blinkt.openvpn.fragments

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.widget.Toast
import de.blinkt.openvpn.R
import de.blinkt.openvpn.VpnProfile
import de.blinkt.openvpn.core.Connection
import de.blinkt.openvpn.core.Preferences
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

/**
 * Quick test whether a server answers, without connecting the VPN.
 * It does not test certificates or passwords.
 */
object ServerCheck {
    private const val TIMEOUT = 4000

    enum class State { OK, FAILED, UNKNOWN, NO_SERVER }

    data class Result(val state: State, val ms: Long = 0)

    fun probe(context: Context, profile: VpnProfile): Result {
        val enabled = profile.mConnections.filter { it.mEnabled }
        if (enabled.isEmpty()) return Result(State.NO_SERVER)
        // "Failed" is only certain if every server of the profile was tested
        var state = if (enabled.size > 3) State.UNKNOWN else State.FAILED
        for (remote in enabled.take(3)) {
            val signed = profile.mUseTLSAuth || remote.mCustomConfiguration.contains("tls-crypt")
                    || (profile.mUseCustomConfig && profile.mCustomConfigOptions.orEmpty().contains("tls-crypt"))
            // A test without the proxy of the profile would say nothing
            if (remote.mProxyType != Connection.ProxyType.NONE || (remote.mUseUdp && signed)) {
                state = State.UNKNOWN
                continue
            }
            try {
                return Result(State.OK, if (remote.mUseUdp) udp(context, remote) else tcp(context, remote))
            } catch (_: Exception) {
            }
        }
        return Result(state)
    }

    fun check(context: Context, profile: VpnProfile): String {
        val result = probe(context, profile)
        return when (result.state) {
            State.OK -> context.getString(R.string.check_ok, result.ms)
            State.FAILED -> context.getString(R.string.check_failed)
            State.UNKNOWN -> context.getString(R.string.check_unknown)
            State.NO_SERVER -> context.getString(R.string.check_no_server)
        }
    }

    /** Runs [connect] right away unless the server surely does not answer, then asks first. */
    fun beforeConnect(activity: Activity, profile: VpnProfile, connect: () -> Unit, cancel: () -> Unit = {}) {
        if (!Preferences.getDefaultSharedPreferences(activity).getBoolean("checkBeforeConnect", true)) {
            connect()
            return
        }
        Toast.makeText(activity, R.string.check_running, Toast.LENGTH_SHORT).show()
        val app = activity.applicationContext
        Thread {
            val result = probe(app, profile)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result.state != State.FAILED) connect()
                else AlertDialog.Builder(activity)
                    .setMessage(R.string.check_failed_question)
                    .setPositiveButton(R.string.connect_anyway) { _, _ -> connect() }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> cancel() }
                    .setOnCancelListener { cancel() }
                    .show()
            }
        }.start()
    }

    /** The network below the VPN, so that a running VPN does not distort the result. */
    private fun direct(context: Context) =
        context.getSystemService(ConnectivityManager::class.java).let { manager ->
            @Suppress("DEPRECATION")
            manager.allNetworks.firstOrNull {
                val c = manager.getNetworkCapabilities(it)
                c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        }

    private fun tcp(context: Context, remote: Connection): Long = Socket().use { socket ->
        // Binding can be refused while the VPN is running, then the check goes through it
        try { direct(context)?.bindSocket(socket) } catch (_: Exception) { }
        val address = InetSocketAddress(remote.mServerName, remote.mServerPort.trim().toInt())
        val start = SystemClock.elapsedRealtime()
        socket.connect(address, TIMEOUT)
        SystemClock.elapsedRealtime() - start
    }

    private fun udp(context: Context, remote: Connection): Long = DatagramSocket().use { socket ->
        try { direct(context)?.bindSocket(socket) } catch (_: Exception) { }
        socket.soTimeout = TIMEOUT / 2
        socket.connect(InetSocketAddress(remote.mServerName, remote.mServerPort.trim().toInt()))
        // First packet of the OpenVPN handshake: opcode, session id, no acks, packet id 0
        val hello = ByteArray(14)
        hello[0] = 0x38
        val session = ByteArray(8).also { SecureRandom().nextBytes(it) }
        session.copyInto(hello, 1)
        val answer = DatagramPacket(ByteArray(1500), 1500)
        val start = SystemClock.elapsedRealtime()
        var error: Exception? = null
        for (attempt in 1..2) {
            try {
                socket.send(DatagramPacket(hello, hello.size))
                socket.receive(answer)
                // Opcode 8 is the server's reply to the hello
                if (answer.length > 0 && (answer.data[0].toInt() and 0xff) shr 3 == 8)
                    return@use SystemClock.elapsedRealtime() - start
            } catch (e: Exception) {
                error = e
            }
        }
        throw error ?: IllegalStateException("unexpected answer")
    }
}
