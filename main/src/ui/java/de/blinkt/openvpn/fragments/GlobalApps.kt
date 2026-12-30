package de.blinkt.openvpn.fragments

import android.content.Context
import de.blinkt.openvpn.VpnProfile
import de.blinkt.openvpn.core.Preferences
import de.blinkt.openvpn.core.ProfileManager

/** One app list shared by all profiles. GPLv2, same as the rest of the project. */
object GlobalApps {
    private const val APPS = "globalApps"
    private const val DISALLOW = "globalAppsDisallow"
    private const val BYPASS = "globalAppsBypass"

    private fun prefs(c: Context) = Preferences.getDefaultSharedPreferences(c)

    /** Copies the shared list into the profile. Returns false if no list was saved. */
    fun applyTo(c: Context, p: VpnProfile): Boolean {
        val apps = prefs(c).getStringSet(APPS, null) ?: return false
        p.mAllowedAppsVpn = HashSet(apps)
        p.mAllowedAppsVpnAreDisallowed = prefs(c).getBoolean(DISALLOW, true)
        p.mAllowAppVpnBypass = prefs(c).getBoolean(BYPASS, false)
        return true
    }

    fun saveForAll(c: Context, source: VpnProfile) {
        prefs(c).edit()
            .putStringSet(APPS, HashSet(source.mAllowedAppsVpn))
            .putBoolean(DISALLOW, source.mAllowedAppsVpnAreDisallowed)
            .putBoolean(BYPASS, source.mAllowAppVpnBypass)
            .apply()
        for (p in ProfileManager.getInstance(c).profiles) {
            // Managed profiles must keep the settings of their administrator
            if (!p.mUserEditable) continue
            applyTo(c, p)
            ProfileManager.saveProfile(c, p)
        }
    }

    /** New profiles stop getting the list. Existing profiles are not changed. */
    fun forget(c: Context) {
        prefs(c).edit().remove(APPS).remove(DISALLOW).remove(BYPASS).apply()
    }
}
