package dev.pranav.applock.features.appicon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import dev.pranav.applock.R

/**
 * Switchable home-screen icon & name. Each option is an <activity-alias> in the manifest;
 * exactly one is enabled at a time. (Android only allows icons/names built into the app.)
 */
object AppIcons {
    data class Option(val id: String, val label: String, val iconRes: Int)

    val options = listOf(
        Option("LauncherDefault", "App Lock", R.mipmap.ic_launcher),
        Option("LauncherLove", "Love Lock", R.mipmap.ic_launcher_love),
        Option("LauncherMoon", "Goodnight", R.mipmap.ic_launcher_moon),
        Option("LauncherCalc", "Calculator", R.mipmap.ic_launcher_calc),
        Option("LauncherNotes", "Notes", R.mipmap.ic_launcher_notes),
        Option("LauncherWeather", "Weather", R.mipmap.ic_launcher_weather),
    )

    // Alias class names live in the code namespace, not the (possibly different) application id
    private fun component(context: Context, id: String) =
        ComponentName(context.packageName, "dev.pranav.applock.$id")

    fun current(context: Context): Option {
        val pm = context.packageManager
        return options.firstOrNull { o ->
            when (pm.getComponentEnabledSetting(component(context, o.id))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> o.id == "LauncherDefault"
                else -> false
            }
        } ?: options.first()
    }

    fun apply(context: Context, option: Option) {
        val pm = context.packageManager
        // Enable the new one first so there's never a moment with no launcher icon
        pm.setComponentEnabledSetting(
            component(context, option.id),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        options.filter { it.id != option.id }.forEach {
            pm.setComponentEnabledSetting(
                component(context, it.id),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}
