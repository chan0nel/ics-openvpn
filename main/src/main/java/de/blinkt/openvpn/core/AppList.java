package de.blinkt.openvpn.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;

import de.blinkt.openvpn.VpnProfile;

/** App list shared by all profiles. GPLv2, same as the rest of the project. */
public class AppList {
    private static final String APPS = "globalApps";
    private static final String DISALLOW = "globalAppsDisallow";
    private static final String BYPASS = "globalAppsBypass";

    public HashSet<String> apps = new HashSet<>();
    public boolean disallow = true;
    public boolean bypass = false;

    public static AppList shared(Context c) {
        SharedPreferences p = Preferences.getDefaultSharedPreferences(c);
        AppList l = new AppList();
        l.apps = new HashSet<>(p.getStringSet(APPS, new HashSet<>()));
        l.disallow = p.getBoolean(DISALLOW, true);
        l.bypass = p.getBoolean(BYPASS, false);
        return l;
    }

    public static void save(Context c, VpnProfile source) {
        Preferences.getDefaultSharedPreferences(c).edit()
                .putStringSet(APPS, new HashSet<>(source.mAllowedAppsVpn))
                .putBoolean(DISALLOW, source.mAllowedAppsVpnAreDisallowed)
                .putBoolean(BYPASS, source.mAllowAppVpnBypass)
                .apply();
    }

    /** The list that applies to this profile. Managed and API profiles keep their own. */
    public static AppList effective(Context c, VpnProfile p) {
        if (!p.mUseOwnApps && p.mUserEditable && p.mProfileCreator == null)
            return shared(c);
        AppList l = new AppList();
        l.apps = new HashSet<>(p.mAllowedAppsVpn);
        l.disallow = p.mAllowedAppsVpnAreDisallowed;
        l.bypass = p.mAllowAppVpnBypass;
        return l;
    }
}
