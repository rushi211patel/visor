package app.visor

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.scheduler.Requirements

/**
 * Goes on with unfinished saving after the phone was restarted or Android closed Visor. Android runs it when there is a
 * connection, for some minutes at a time, and again until nothing is left.
 */
class ResumeService : JobService() {
    private var listener: DownloadManager.Listener? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val manager = Downloads.manager
        fun finishWhenIdle() {
            if (!manager.isInitialized || !manager.isIdle && manager.notMetRequirements == 0) return
            forget()
            jobFinished(params, isNeeded(Downloads.all()))
        }
        val watching = object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) { Downloads.followNetwork(); finishWhenIdle() }
            override fun onIdle(downloadManager: DownloadManager) = finishWhenIdle()
        }
        listener = watching
        manager.addListener(watching)
        manager.resumeDownloads()
        if (manager.isInitialized) Downloads.followNetwork()
        finishWhenIdle()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        forget()
        return true
    }

    private fun forget() {
        listener?.let(Downloads.manager::removeListener)
        listener = null
    }

    companion object {
        private const val ID = 7

        /** What would go on by itself. A pause of the user's own stays a pause. */
        fun isNeeded(downloads: List<Download>) = downloads.any {
            it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED || it.state == Download.STATE_RESTARTING || it.state == Download.STATE_STOPPED && it.stopReason == NO_WIFI
        }

        /** Asks Android to run it, or no longer to. A job that waits or runs is left alone, as asking anew would stop it. */
        fun plan(context: Context, isNeeded: Boolean, requirements: Requirements) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!isNeeded) return jobs.cancel(ID)
            val job = JobInfo.Builder(ID, ComponentName(context, ResumeService::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresCharging(requirements.isChargingRequired).setMinimumLatency(60_000).setPersisted(true).build()
            val old = jobs.getPendingJob(ID)
            if (old == null || old.isRequireCharging != job.isRequireCharging) runCatching { jobs.schedule(job) }
        }
    }
}
