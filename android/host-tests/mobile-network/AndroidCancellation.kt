package android.os

/** Host boundary for Android's signal; production transport installs its real listener. */
class CancellationSignal {
 fun interface OnCancelListener { fun onCancel() }
 private val lock = Any()
 private var canceled = false
 private var listener: OnCancelListener? = null
 val isCanceled: Boolean get() = synchronized(lock) { canceled }
 fun throwIfCanceled() { if (isCanceled) throw OperationCanceledException() }
 fun cancel() {
  val callback = synchronized(lock) { if (canceled) return; canceled = true; listener }
  callback?.onCancel()
 }
 fun setOnCancelListener(value: OnCancelListener?) {
  val notify = synchronized(lock) { listener = value; canceled }
  if (notify) value?.onCancel()
 }
}
class OperationCanceledException : RuntimeException("The operation has been canceled.")
