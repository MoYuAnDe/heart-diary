package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp

internal const val CATALOG_PLAIN = "/api/v2/catalogs"
internal const val CATALOG_MANIFEST = "/api/v2/catalogs?media=1"
internal const val CATALOG_CACHE_PREFIX = "catalog1|"
internal const val CATALOG_PAYLOAD_LIMIT = 1_220_000

internal object ReferenceCachePolicy {
 private const val FRESH_MILLIS = 30 * 60_000L
 private const val RETRY_MILLIS = 60_000L
 val digest = Regex("[a-f0-9]{64}")

 fun fresh(now:Long,validated:Long?)=validated!=null&&validated>=0&&now>=validated&&now-validated<FRESH_MILLIS
 fun backingOff(now:Long,last:Long?)=last!=null&&now>=last&&now-last<RETRY_MILLIS
 fun catalogKey(origin:String,stamp:RequestStamp)=CATALOG_CACHE_PREFIX+cacheDigest("$origin|${stamp.accountKey}|${stamp.datasetEpoch}|${stamp.deviceId}")
}
