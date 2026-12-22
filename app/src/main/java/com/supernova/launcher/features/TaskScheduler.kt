package com.supernova.launcher.features

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Timed and scheduled AI work: alarms wake the receiver, which runs the
// chat or the agent in the background and notifies with the result.
object TaskScheduler {

    fun schedule(context: Context, task: FeatureStore.ScheduledTask) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, TaskReceiver::class.java)
            .putExtra(TaskReceiver.EXTRA_ID, task.id)
        val pi = PendingIntent.getBroadcast(
            context, task.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val trigger = task.triggerEpochMs.coerceAtLeast(System.currentTimeMillis() + 5_000)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarm.canScheduleExactAlarms()) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            } else {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            }
        }.onFailure {
            runCatching { alarm.set(AlarmManager.RTC_WAKEUP, trigger, pi) }
        }
    }

    fun cancel(context: Context, task: FeatureStore.ScheduledTask) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, TaskReceiver::class.java).putExtra(TaskReceiver.EXTRA_ID, task.id)
        val pi = PendingIntent.getBroadcast(
            context, task.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { alarm.cancel(pi) }
    }
}

class TaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val app = context.applicationContext
        val task = FeatureStore.tasks(app).firstOrNull { it.id == id } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (task.agent) {
                    var last = ""
                    AgentEngine.runTask(app, task.prompt) { update ->
                        last = update.status
                        if (update.done) FeatureStore.notifyAi(app, "Scheduled task done", update.summary.ifBlank { last })
                    }
                    FeatureStore.notifyAi(app, "Scheduled task done", last)
                } else {
                    val answer = AiEngine.askOnce(app, task.prompt).getOrElse { it.message ?: "The scheduled task failed." }
                    FeatureStore.notifyAi(app, "Scheduled task", answer)
                }
                if (task.daily) {
                    val next = task.copy(triggerEpochMs = System.currentTimeMillis() + 86_400_000L)
                    FeatureStore.removeTask(app, id)
                    FeatureStore.addTask(app, next)
                    TaskScheduler.schedule(app, next)
                } else {
                    FeatureStore.removeTask(app, id)
                }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object { const val EXTRA_ID = "task_id" }
}
