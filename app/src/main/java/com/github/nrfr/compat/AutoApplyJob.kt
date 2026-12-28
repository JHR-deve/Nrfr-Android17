package com.github.nrfr.compat

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.github.nrfr.manager.CarrierConfigManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider

class AutoApplyShizukuProvider : ShizukuProvider() {
    override fun onCreate(): Boolean {
        val created = super.onCreate()
        if (created) {
            val app = requireNotNull(context).applicationContext
            Shizuku.addBinderReceivedListenerSticky { AutoApplyJob.schedule(app) }
        }
        return created
    }
}

class AutoApplyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) AutoApplyJob.schedule(context)
    }
}

class AutoApplyJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            try {
                withContext(Dispatchers.IO) { applySavedCountries() }
            } finally {
                if (running === coroutineContext[Job]) {
                    running = null
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val interrupted = running
        running = null
        interrupted?.cancel()
        return false
    }

    private suspend fun applySavedCountries() {
        if (!canApply(this)) return

        // Starting Shizuku can precede telephony readiness. Retry briefly for late SIMs.
        val failed = mutableSetOf<Int>()
        repeat(4) { attempt ->
            if (!canApply(this) || !CountryOverrideCoordinator.hasPendingAutoApply(this)) return
            val sims = CarrierConfigManager.getSimCards(this).filter { it.isReady }
            for (sim in sims) {
                currentCoroutineContext().ensureActive()
                if (!canApply(this)) return
                if (sim.subId in failed) continue
                try {
                    if (CountryOverrideCoordinator.reapplyAfterBoot(this, sim.subId, sim.slot - 1)) {
                        revisionValue.value++
                    }
                } catch (failure: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                } catch (failure: Exception) {
                    failed.add(sim.subId)
                    Log.w(TAG, "Unable to reapply the country for slot ${sim.slot}", failure)
                }
            }
            if (attempt < 3 && CountryOverrideCoordinator.hasPendingAutoApply(this)) delay(3_000)
        }
    }

    companion object {
        private const val TAG = "NrfrAutoApply"
        private const val JOB_ID = 74_017
        private val revisionValue = MutableStateFlow(0)
        val revision = revisionValue.asStateFlow()

        fun schedule(context: Context) {
            if (!canApply(context) || !CountryOverrideCoordinator.hasPendingAutoApply(context)) return
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, AutoApplyJob::class.java))
                .setOverrideDeadline(0)
                .build()
            if (scheduler.schedule(job) == JobScheduler.RESULT_FAILURE) {
                Log.w(TAG, "Unable to schedule automatic SIM country reapply")
            }
        }

        private fun canApply(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED &&
                runCatching {
                    Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
    }
}
