package cn.heartdiary.m1.lab.sync
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cn.heartdiary.m1.lab.LabEngine
import cn.heartdiary.m1.lab.SubmissionDelivery
import kotlinx.coroutines.CancellationException
class SubmitWorker(context:Context,parameters:WorkerParameters):CoroutineWorker(context,parameters){
 override suspend fun doWork():Result {
  val id=inputData.getString("operationId")?:return Result.failure();val account=inputData.getString("accountKey")?:return Result.failure()
  return try{val engine=LabEngine.get(applicationContext,restoreQueue=false);if(engine.state.value.accountKey!=account)Result.success() else when(engine.deliverSubmitted(id)){SubmissionDelivery.ACKNOWLEDGED,SubmissionDelivery.PAUSED->Result.success();SubmissionDelivery.RETRY->Result.retry()}}catch(e:CancellationException){throw e}catch(_:IllegalStateException){Result.failure()}catch(_:java.io.IOException){Result.retry()}catch(_:Exception){Result.failure()}
 }
}
