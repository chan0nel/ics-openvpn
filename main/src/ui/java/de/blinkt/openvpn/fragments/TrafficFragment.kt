package de.blinkt.openvpn.fragments

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import de.blinkt.openvpn.R
import java.util.Calendar

/** Internet usage of the whole phone as counted by Android. */
class TrafficFragment : Fragment() {
    private lateinit var content: LinearLayout
    private var month = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        return ScrollView(requireContext()).apply { addView(content) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun text(value: String, size: Float = 16f) {
        content.addView(TextView(requireContext()).apply {
            text = value
            textSize = size
            setPadding(0, 12, 0, 12)
        })
    }

    private fun button(label: Int, action: () -> Unit) {
        content.addView(Button(requireContext()).apply {
            setText(label)
            setOnClickListener { action() }
        })
    }

    private fun hasAccess(): Boolean {
        val ops = requireContext().getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), requireContext().packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun refresh() {
        content.removeAllViews()
        if (!hasAccess()) {
            text(getString(R.string.traffic_need_access))
            button(R.string.traffic_open_settings) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            return
        }
        button(if (month) R.string.traffic_show_today else R.string.traffic_show_month) {
            month = !month
            refresh()
        }
        text(getString(if (month) R.string.traffic_month else R.string.traffic_today), 20f)
        text(getString(R.string.loading))

        val context = requireContext().applicationContext
        val wantMonth = month
        Thread {
            val lines = load(context, wantMonth)
            activity?.runOnUiThread {
                if (!isAdded || wantMonth != month || content.childCount == 0) return@runOnUiThread
                content.removeViewAt(content.childCount - 1)
                lines.forEach { text(it) }
            }
        }.start()
    }

    private fun load(context: Context, wantMonth: Boolean): List<String> {
        val start = Calendar.getInstance().apply {
            if (wantMonth) set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val end = System.currentTimeMillis()
        val manager = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        val perUid = HashMap<Int, Long>()
        val lines = mutableListOf<String>()
        fun size(bytes: Long) = Formatter.formatFileSize(context, bytes)

        @Suppress("DEPRECATION")
        val networks = listOf(
            ConnectivityManager.TYPE_WIFI to R.string.traffic_wifi,
            ConnectivityManager.TYPE_MOBILE to R.string.traffic_mobile
        )
        for ((type, name) in networks) {
            try {
                val total = manager.querySummaryForDevice(type, null, start, end)
                lines.add(context.getString(name, size(total.rxBytes), size(total.txBytes)))
                val stats = manager.querySummary(type, null, start, end)
                val bucket = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(bucket)
                    perUid[bucket.uid] = (perUid[bucket.uid] ?: 0L) + bucket.rxBytes + bucket.txBytes
                }
                stats.close()
            } catch (e: Exception) {
                // Mobile statistics are not readable on some Android versions
                lines.add(context.getString(R.string.traffic_unavailable, e.javaClass.simpleName))
            }
        }

        val pm = context.packageManager
        perUid.entries.sortedByDescending { it.value }.take(20).forEach { (uid, bytes) ->
            val pkg = pm.getPackagesForUid(uid)?.firstOrNull()
            val label = if (pkg == null) context.getString(R.string.traffic_system, uid)
            else try {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (e: Exception) {
                pkg
            }
            lines.add("$label: ${size(bytes)}")
        }
        return lines
    }
}
