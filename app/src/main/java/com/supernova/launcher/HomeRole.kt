package com.supernova.launcher

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

// Becoming the default home app, across the supported range. Android 10 (Q)
// added RoleManager; on Android 9 there is no role API, so held-ness is read
// from whoever resolves the HOME intent and the ask is the system's home
// picker. Every call site goes through here so the version split lives once.
object HomeRole {

    private val homeIntent: Intent
        get() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    // Whether asking is possible at all. Pre-Q always can: the home-settings
    // screen is a platform activity.
    fun isAvailable(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)
                ?.isRoleAvailable(RoleManager.ROLE_HOME) == true
        } else {
            true
        }

    fun isHeld(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)
                ?.isRoleHeld(RoleManager.ROLE_HOME) == true
        } else {
            defaultHomePackage(context) == context.packageName
        }

    // True when we could ask the user to switch to us.
    fun isNeeded(context: Context): Boolean = isAvailable(context) && !isHeld(context)

    // The ask: the role dialog on Q+, the system home picker on P. Null when
    // the platform offers neither.
    fun requestIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)
                ?.createRequestRoleIntent(RoleManager.ROLE_HOME)
        } else {
            Intent(Settings.ACTION_HOME_SETTINGS)
        }

    // Package of the current default home, or null. With several launchers
    // installed and no default chosen this resolves to the system resolver,
    // which is not our package - exactly the "not held" answer we want.
    fun defaultHomePackage(context: Context): String? = runCatching {
        context.packageManager
            .resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    }.getOrNull()

    fun defaultHomeLabel(context: Context): CharSequence? = runCatching {
        context.packageManager
            .resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.loadLabel(context.packageManager)
    }.getOrNull()

    // Where to send someone who wants to change an already-granted default.
    fun homeSettingsIntent(): Intent = Intent(Settings.ACTION_HOME_SETTINGS)

    // The home role is somewhere else now (an OEM's cleanup, an update, or
    // another launcher taking it while we weren't running): a notification
    // that asks for it back, since the phone would otherwise quietly keep
    // opening the other launcher. Silent when we are (still) home.
    // True when another app is home now (a role we could still ask for).
    private fun homeIsLost(context: Context): Boolean = !isHeld(context) && isAvailable(context)

    fun notifyIfLost(context: Context) {
        val ask = requestIntent(context)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        if (!homeIsLost(context) || ask == null || manager == null) return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                android.app.NotificationChannel(
                    CHANNEL, "Home app", android.app.NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "When another launcher has taken over the home screen"
                }
            )
        }
        val pi = android.app.PendingIntent.getActivity(
            context, NOTIFY_ID, ask,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notification = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Supernova is not your home app")
            .setContentText("Another launcher took over the home screen. Tap to set Supernova back.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(context).notify(NOTIFY_ID, notification)
        }
    }

    // Takes back a notification once we are home again.
    fun clearLostNotification(context: Context) {
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(context).cancel(NOTIFY_ID)
        }
    }

    private const val CHANNEL = "supernova_home"
    private const val NOTIFY_ID = 4210
}
