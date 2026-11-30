package cn.heartdiary.m1.lab.media

import android.content.Context
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.ContentProtection

/** Store handles belong to the scope that supplies the validity check. */
internal class MediaFiles(val context:Context,private val protection:ContentProtection) {
 val http=MediaHttp()
 val stickerAssets by lazy { StickerAssetRepository(this) }
 fun originals(current:(RequestStamp)->Boolean)=OriginalStore(context,protection,current)
}
