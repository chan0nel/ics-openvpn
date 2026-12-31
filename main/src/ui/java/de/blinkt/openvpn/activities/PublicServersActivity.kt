package de.blinkt.openvpn.activities

import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import de.blinkt.openvpn.R
import de.blinkt.openvpn.VpnProfile
import de.blinkt.openvpn.core.ConfigParser
import de.blinkt.openvpn.fragments.ServerCheck
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.text.DateFormat
import java.util.Date
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Loads the public list of the VPN Gate project and tests its servers. */
class PublicServersActivity : BaseActivity() {
    private class Server(val title: String, val country: String, val config: String, val profile: VpnProfile) {
        var result: ServerCheck.Result? = null
    }

    private val servers = mutableListOf<Server>()
    private lateinit var adapter: ArrayAdapter<String>
    private lateinit var status: TextView
    private val pool = Executors.newFixedThreadPool(3)
    private val waiting = ArrayDeque<Server>()
    private lateinit var refresh: Button
    private lateinit var more: Button
    private var loading = false

    companion object {
        private const val LIST_MAX_AGE = 3 * 60 * 60 * 1000L
        private const val REFRESH_PAUSE = 10 * 60 * 1000L
        private const val RESULT_MAX_AGE = 10 * 60 * 1000L
        private const val PAGE = 10

        /** Test results by server name with their time, kept while the app process lives. */
        private val results = HashMap<String, Pair<Long, ServerCheck.Result>>()
    }

    private val cacheFile get() = File(filesDir, "vpngate.csv")
    private val prefs get() = getSharedPreferences("vpngate", MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = layoutInflater.inflate(R.layout.public_servers, null)
        setUpEdgeEdgeInsetsListener(view, R.id.root_linear_layout)
        setContentView(view)
        setTitle(R.string.public_servers)

        status = view.findViewById(R.id.public_status)
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        val list = view.findViewById<ListView>(R.id.public_list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> add(servers[position]) }

        refresh = view.findViewById(R.id.public_refresh)
        more = view.findViewById(R.id.public_more)
        refresh.setOnClickListener {
            if (System.currentTimeMillis() - prefs.getLong("tried", 0) < REFRESH_PAUSE)
                Toast.makeText(this, R.string.public_too_soon, Toast.LENGTH_SHORT).show()
            else
                fetch(download = true)
        }
        more.setOnClickListener { showNextPage() }

        // Download only if there is no recent copy and the last try was not just now
        val now = System.currentTimeMillis()
        val old = !cacheFile.exists() || now - cacheFile.lastModified() > LIST_MAX_AGE
        fetch(download = old && now - prefs.getLong("tried", 0) >= REFRESH_PAUSE)
    }

    private fun fetch(download: Boolean) {
        if (loading) return
        loading = true
        status.setText(R.string.public_loading)
        // Failed tries count as well, so an unreachable site is not asked again and again
        if (download) prefs.edit().putLong("tried", System.currentTimeMillis()).apply()
        Thread {
            var failed = false
            if (download) {
                try {
                    download()
                } catch (e: Exception) {
                    failed = true
                }
            }
            val loaded = try {
                load()
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                loading = false
                if (!isDestroyed) show(loaded, failed)
            }
        }.start()
    }

    private fun download() {
        val connection = URL("https://www.vpngate.net/api/iphone/").openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.setRequestProperty("User-Agent", "TunPick")
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            // An error page must not replace a good copy
            if (!text.contains("OpenVPN_ConfigData_Base64")) throw IOException("Unexpected answer")
            cacheFile.writeText(text)
        } finally {
            connection.disconnect()
        }
    }

    override fun onDestroy() {
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun load(): List<Server> {
        val lines = cacheFile.readLines()

        val header = lines.first { it.startsWith("#") }.removePrefix("#").split(",")
        val country = header.indexOf("CountryLong")
        val ip = header.indexOf("IP")
        val config = header.indexOf("OpenVPN_ConfigData_Base64")

        // The list is long, the first usable entries are enough
        return lines.asSequence()
            .filterNot { it.startsWith("#") || it.startsWith("*") }
            .mapNotNull { line ->
                try {
                    // Fields may contain commas, so the config is taken from the end
                    val fields = line.split(",")
                    val text = String(Base64.decode(fields.last(), Base64.DEFAULT))
                    val parser = ConfigParser()
                    parser.parseConfig(StringReader(text))
                    val name = fields[country] + " " + fields[ip]
                    check(config == header.size - 1)
                    Server(name, fields[country], text, parser.convertProfile())
                } catch (e: Exception) {
                    null
                }
            }
            .take(30)
            .toList()
    }

    private fun show(loaded: List<Server>?, failed: Boolean) {
        if (loaded.isNullOrEmpty()) {
            status.setText(R.string.public_failed)
            return
        }
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(cacheFile.lastModified()))
        var text = getString(R.string.public_warning) + "\n" + getString(R.string.public_date, date)
        if (failed) text += "\n" + getString(R.string.public_failed)
        status.text = text
        servers.clear()
        waiting.clear()
        waiting.addAll(loaded)
        showNextPage()
    }

    private fun showNextPage() {
        val app = applicationContext
        repeat(minOf(PAGE, waiting.size)) {
            val server = waiting.removeFirst()
            servers.add(server)
            val known = results[server.title]
            if (known != null && System.currentTimeMillis() - known.first < RESULT_MAX_AGE) {
                server.result = known.second
            } else {
                pool.execute {
                    val result = ServerCheck.probe(app, server.profile)
                    runOnUiThread {
                        server.result = result
                        results[server.title] = System.currentTimeMillis() to result
                        update()
                    }
                }
            }
        }
        more.visibility = if (waiting.isEmpty()) View.GONE else View.VISIBLE
        update()
    }

    private fun update() {
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(servers.map {
            val r = it.result
            val text = when (r?.state) {
                null -> getString(R.string.check_running)
                ServerCheck.State.OK -> getString(R.string.check_ok, r.ms)
                ServerCheck.State.FAILED -> getString(R.string.check_failed)
                else -> getString(R.string.check_unknown)
            }
            it.title + "\n" + text
        })
        adapter.notifyDataSetChanged()
    }

    private fun add(server: Server) {
        startActivity(
            Intent(this, ConfigConverter::class.java)
                .setAction(ConfigConverter.IMPORT_PROFILE_DATA)
                .putExtra(Intent.EXTRA_TEXT, server.config)
                .putExtra("profileName", server.title)
        )
    }
}
