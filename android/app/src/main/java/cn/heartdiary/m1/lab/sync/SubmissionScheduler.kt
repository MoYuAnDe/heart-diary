package cn.heartdiary.m1.lab.sync

import android.content.Context
import androidx.work.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class SubmissionScheduler(private val context:Context) {
 suspend fun enqueue(account:String,id:String,replace:Boolean):UUID {
  val request=OneTimeWorkRequestBuilder<SubmitWorker>().setInputData(workDataOf("operationId" to id,"accountKey" to account)).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build()).setBackoffCriteria(BackoffPolicy.EXPONENTIAL,10,java.util.concurrent.TimeUnit.SECONDS).addTag("account-$account").build()
  withContext(Dispatchers.IO){WorkManager.getInstance(context).enqueueUniqueWork("operation-$id",if(replace)ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,request).result.get(10,java.util.concurrent.TimeUnit.SECONDS)}
  return request.id
 }
 suspend fun cancel(id:String)=withContext(Dispatchers.IO){
  // Room already fenced the operation. A scheduler failure must not hide a committed removal.
  runCatching{WorkManager.getInstance(context).cancelUniqueWork("operation-$id").result.get(10,java.util.concurrent.TimeUnit.SECONDS)}
   .onFailure{android.util.Log.w("LocalDraftDeletion","Scheduler cancellation deferred; the local operation is superseded")}
  Unit
 }
}
