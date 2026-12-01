package com.apingu.purchasesales.cloud

import android.content.Context
import androidx.work.*
import com.apingu.purchasesales.BuildConfig
import com.apingu.purchasesales.PurchaseSalesApplication
import java.util.concurrent.TimeUnit

class CloudBackupWorker(context: Context,params: WorkerParameters): CoroutineWorker(context,params){
    override suspend fun doWork(): Result {
        if(!BuildConfig.CLOUD_BACKUP_ENABLED)return Result.success()
        val state=CloudState(applicationContext)
        if(!state.ready)return Result.success()
        return try {
            CloudCoordinator.sync(applicationContext as PurchaseSalesApplication,inputData.getBoolean("force",false))
            Result.success()
        } catch(e:CloudFailure){
            state.setStatus(e.message ?: "Cloud backup failed")
            if(e.status in listOf(401,403,409,413))Result.failure() else Result.retry()
        } catch(e:Exception){
            state.setStatus(e.message?.take(200) ?: "Backup pending")
            Result.retry()
        }
    }
    companion object {
        private val network=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        fun changed(context: Context){
            if(!BuildConfig.CLOUD_BACKUP_ENABLED)return
            val state=CloudState(context)
            if(!state.ready)return
            state.markDirty()
            state.setStatus("Changes awaiting backup")
            val request=OneTimeWorkRequestBuilder<CloudBackupWorker>()
                .setConstraints(network).setInitialDelay(5,TimeUnit.SECONDS).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("account-cloud-backup",ExistingWorkPolicy.APPEND_OR_REPLACE,request)
        }
        fun now(context: Context){
            if(!BuildConfig.CLOUD_BACKUP_ENABLED)return
            val request=OneTimeWorkRequestBuilder<CloudBackupWorker>()
                .setConstraints(network).setInputData(workDataOf("force" to true)).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("account-cloud-backup",ExistingWorkPolicy.APPEND_OR_REPLACE,request)
        }
        fun periodic(context: Context){
            if(!BuildConfig.CLOUD_BACKUP_ENABLED)return
            val request=PeriodicWorkRequestBuilder<CloudBackupWorker>(6,TimeUnit.HOURS)
                .setConstraints(network).setInputData(workDataOf("force" to true)).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork("account-cloud-periodic",ExistingPeriodicWorkPolicy.KEEP,request)
        }
    }
}
