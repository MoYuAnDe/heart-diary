package cn.heartdiary.m1.lab.ui

import android.net.Uri
import androidx.compose.runtime.*
import cn.heartdiary.m1.lab.data.PageStamp

/** A picker result is already user-authorized, but may arrive before ON_RESUME opens the privacy gate. */
internal data class SitesPickedDocuments(val page:PageStamp,val uris:List<Uri>)

@Composable internal fun AcceptSitesPickedDocuments(
    selection:SitesPickedDocuments?,isCurrent:(PageStamp)->Boolean,
    consume:(SitesPickedDocuments)->Boolean,act:PageAction,
    accept:suspend (SitesPickedDocuments)->Unit,
) {
    val visible=LocalPrivateUiVisible.current
    val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
    val current by rememberUpdatedState(isCurrent)
    val claim by rememberUpdatedState(consume)
    val dispatch by rememberUpdatedState(act)
    val receive by rememberUpdatedState(accept)
    LaunchedEffect(selection,visible) {
        val result=selection?:return@LaunchedEffect
        if(!current(result.page)){claim(result);return@LaunchedEffect}
        if(!visible||!visibleNow())return@LaunchedEffect
        // A rejected navigator dispatch leaves the result queued for the next visible pass.
        dispatch(action@{
            if(!visibleNow())return@action
            if(!current(result.page)){claim(result);return@action}
            if(claim(result))receive(result)
        })
    }
}
