package android.os

internal object SystemClock {
 fun elapsedRealtime():Long=System.nanoTime()/1_000_000
}
