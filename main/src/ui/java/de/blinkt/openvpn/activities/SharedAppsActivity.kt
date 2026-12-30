package de.blinkt.openvpn.activities

import android.os.Bundle
import de.blinkt.openvpn.R
import de.blinkt.openvpn.fragments.Settings_Allowed_Apps

/** Settings screen for the app list shared by all profiles. */
class SharedAppsActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = layoutInflater.inflate(R.layout.shared_apps_activity, null)
        setUpEdgeEdgeInsetsListener(view, R.id.root_linear_layout)
        setContentView(view)
        if (savedInstanceState == null) {
            val fragment = Settings_Allowed_Apps()
            fragment.arguments = Bundle().apply { putBoolean(Settings_Allowed_Apps.ARG_SHARED, true) }
            supportFragmentManager.beginTransaction().add(R.id.shared_apps_container, fragment).commit()
        }
    }
}
