package com.mastersoft.velocast.host.boot

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.util.Log
import com.mastersoft.velocast.host.status.HostAppServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Direct-Boot-aware [JobService] executing [BootRecoveryCoordinator] across the bounded
 * 10-minute post-reboot Wi-Fi / Wireless debugging recovery window.
 */
class BootRecoveryJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val triggerName = params.extras.getString(EXTRA_TRIGGER)
        val trigger = BootTrigger.entries.firstOrNull { it.name == triggerName }
            ?: BootTrigger.BOOT_COMPLETED

        activeJob?.cancel()
        activeJob = serviceScope.launch {
            try {
                val status = HostAppServices.bootCoordinator(applicationContext)
                    .handleBootTrigger(trigger)
                Log.i(
                    TAG,
                    "Boot recovery finished: trigger=$trigger phase=${status.phase} " +
                        "restored=${status.wirelessDebuggingRestored} " +
                        "durationMs=${status.recoveryDurationMs} " +
                        "reason=${status.failureReason.wireCode}"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Log.w(TAG, "Boot recovery security error", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Boot recovery state error", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        val inProgress = HostAppServices.bootStatusStore(applicationContext)
            .load()
            .phase == BootPhase.IN_PROGRESS
        Log.i(TAG, "BootRecoveryJobService stopped; reschedule=$inProgress")
        return inProgress
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val JOB_ID = 2001
        private const val EXTRA_TRIGGER = "boot_trigger"
        private const val OVERRIDE_DEADLINE_MS = 1_000L
        private const val TAG = "BootRecoveryJobService"

        fun enqueue(context: Context, trigger: BootTrigger) {
            val appContext = context.applicationContext
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE)
                as? JobScheduler
            if (scheduler == null) {
                Log.w(TAG, "JobScheduler unavailable; cannot schedule boot recovery")
                return
            }
            val extras = PersistableBundle().apply {
                putString(EXTRA_TRIGGER, trigger.name)
            }
            val jobInfo = JobInfo.Builder(
                JOB_ID,
                ComponentName(appContext, BootRecoveryJobService::class.java)
            )
                .setMinimumLatency(0L)
                .setOverrideDeadline(OVERRIDE_DEADLINE_MS)
                .setExtras(extras)
                .build()
            val result = scheduler.schedule(jobInfo)
            if (result != JobScheduler.RESULT_SUCCESS) {
                Log.w(TAG, "Failed to schedule BootRecoveryJobService (result=$result)")
            }
        }
    }
}
