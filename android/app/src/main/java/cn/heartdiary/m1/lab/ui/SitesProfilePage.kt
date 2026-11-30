package cn.heartdiary.m1.lab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

internal fun profilePrimaryActionEnabled(form:CoupleForm):Boolean =
    (form.frozen!=null||form.name.trim().length in 1..12)&&(!form.pending||form.frozen!=null)&&!form.leaving&&
        form.phase !in setOf("SENDING","CONFLICT","AUTH_REQUIRED","FORBIDDEN","REVIEW_REQUIRED")

/** V58's My page. Field actions retain the native scoped outbox and conflict protocol. */
@Composable internal fun SitesProfilePage(
    repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,onLogout:()->Unit,
    onAppLockSettings:(()->Unit)?=null,onMessagePermission:(()->Unit)?=null,
) {
    val form by repo.couple.state.collectAsState()
    val scroll=rememberScrollState(s.scroll)
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    var settings by remember(p.nonce){mutableStateOf(false)}
    var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)}
    var pickerStamp by remember{mutableStateOf<PageStamp?>(null)}
    var picked by remember{mutableStateOf<SitesPickedDocuments?>(null)}
    val editable=form.frozen==null&&form.phase!="SENDING"&&!form.leaving
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val captured=pickerStamp;pickerStamp=null
        if(captured!=null&&uri!=null)picked=SitesPickedDocuments(captured,listOf(uri))
    }
    AcceptSitesPickedDocuments(picked,repo::current,{result->if(picked==result){picked=null;true}else false},act){result->
        repo.couple.choose(result.page,result.uris.single())
        // Selecting an avatar is its own explicit action; an unsaved nickname stays private.
        repo.couple.submit(result.page,"avatar")
    }
    LaunchedEffect(scroll.value){if(repo.current(p))repo.scroll(p,scroll.value)}
    Column(Modifier.fillMaxSize().verticalScroll(scroll).imePadding().testTag("profile-screen")) {
        LocalSitesBrandHeader.current(20.dp)
        Column(Modifier.padding(horizontal=20.dp).padding(top=24.dp,bottom=24.dp),
            verticalArrangement=Arrangement.spacedBy(24.dp)) {
            SitesOursSectionHeader("我的"){act{repo.go(p,Screen.OURS)}}
            Surface(color=DiaryWhite,shape=RoundedCornerShape(24.dp),border=BorderStroke(1.dp,DiaryLine),
                modifier=Modifier.fillMaxWidth().testTag("profile-panel")) {
                Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(bottom=8.dp),horizontalAlignment=Alignment.CenterHorizontally,
                        verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(form.local!=null)EntryThumbnail(repo,p,form.local!!.assetId,form.local,
                            modifier=Modifier.size(72.dp).clip(CircleShape),description="我的头像",
                            localStamp=p.scope.copy(entityId="profile-${form.target}",draftRevision=1))
                        else CoupleAvatar(repo,p,JSONObject().put("role",form.target).put("name",form.publishedName.ifBlank{form.name})
                            .put("avatarAssetId",form.avatar?:JSONObject.NULL),72)
                        Text(form.publishedName.ifBlank{form.name},fontSize=20.sp,lineHeight=28.sp,fontWeight=FontWeight.Medium)
                        Text("当前身份：${sitesFeatureRoleName(form.target)}",style=MaterialTheme.typography.bodyMedium,color=DiaryMeta)
                    }
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("我的昵称",style=MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(form.name,{name->
                            if(name.length<=12){val sequence=repo.couple.editVisible(p,name=name)
                                if(sequence!=null)act{repo.couple.persistEdit(p,sequence)}}
                        },enabled=editable,singleLine=true,shape=RoundedCornerShape(12.dp),
                            modifier=Modifier.fillMaxWidth().testTag("profile-name"))
                    }
                    val nameChanged=form.name.trim()!=form.publishedName.trim()
                    val canSave=profilePrimaryActionEnabled(form)&&(form.frozen!=null||nameChanged)
                    Button(enabled=canSave,onClick={focus.clearFocus();keyboard?.hide();act{repo.couple.submit(p,"name")}},
                        shape=RoundedCornerShape(12.dp),
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("profile-save")) {
                        Text(when{form.phase=="SENDING"->"保存中…";form.frozen!=null->"重试上次保存";else->"保存昵称"})
                    }
                    OutlinedButton(enabled=editable&&!form.pending&&pickerStamp==null&&picked==null,onClick={focus.clearFocus();keyboard?.hide();pickerStamp=p;picker.launch(arrayOf("image/jpeg","image/png"))},
                        shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,DiaryLine),contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("profile-avatar")) {
                        DiaryIcon("image-plus",size=17.dp);Spacer(Modifier.width(8.dp));Text("更换头像")
                    }
                    if(form.local!=null&&form.avatar!=form.publishedAvatar&&form.frozen==null&&form.phase=="EDIT")
                        OutlinedButton(enabled=editable&&!form.pending,onClick={act{repo.couple.submit(p,"avatar")}},
                            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("profile-avatar-resume")){Text("保存这张头像")}
                    if(form.phase in setOf("PENDING","CONFLICT","AUTH_REQUIRED","FORBIDDEN","REVIEW_REQUIRED")||
                        form.pending&&form.message.startsWith("尚未保存")) {
                        EditorStatusNotice(editorStatusCopy(form.phase,form.message,form.frozen!=null,form.pending),
                            form.message,true,Modifier.testTag("profile-status"))
                    }
                    if(form.phase=="CONFLICT"&&form.remote!=null)OutlinedButton(onClick={review=JSONObject(form.remote.toString())},
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("profile-review")){Text("重新核对")}
                    if(form.phase=="REVIEW_REQUIRED"&&form.frozen!=null)OutlinedButton(onClick={act{repo.couple.reopenRefused(p,checkNotNull(form.frozen))}},
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("profile-rejected-review")){Text("查看上次保存结果")}
                    if(BuildConfig.LEGACY_FIXTURE_LOGIN)TextButton(onClick=onLogout,
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("logout")) {
                        Text("退出登录",color=MaterialTheme.colorScheme.error)
                    }
                }
            }
            TextButton(onClick={settings=true},modifier=Modifier.heightIn(min=48.dp).testTag("profile-app-settings")) {
                DiaryIcon("settings",size=17.dp);Spacer(Modifier.width(8.dp));Text("应用设置")
            }
        }
    }
    if(settings)AlertDialog(onDismissRequest={settings=false},
        modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("profile-app-settings-dialog"),
        title={Text("应用设置")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            DestinationRow("草稿箱","draft","ours-drafts"){settings=false;act{repo.go(p,Screen.DRAFTS)}}
            DestinationRow("回收站","trash","ours-trash"){settings=false;act{repo.go(p,Screen.TRASH)}}
            if(onMessagePermission!=null)DestinationRow("系统消息通知","bell","ours-system-messages"){settings=false;onMessagePermission()}
            if(onAppLockSettings!=null)DestinationRow("隐私与应用锁","lock","ours-app-lock"){settings=false;onAppLockSettings()}
            DestinationRow("关于心动日记","book","ours-about"){settings=false;act{repo.go(p,Screen.ABOUT)}}
            if(form.phase!="SAVED"&&form.target.isNotBlank())LocalDraftDeleteAction(repo,p,"couple",form.target,act){
                settings=false;repo.go(p,Screen.PROFILE,p.scope.accountKey,push=false)
            }
        }
    },confirmButton={TextButton(onClick={settings=false}){Text("关闭")}})
    review?.let{shown->AlertDialog(onDismissRequest={review=null},title={Text("核对资料")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("当前昵称：${shown.optString("name")}")
            CoupleAvatar(repo,p,shown,64)
            Text("本次输入的昵称：${form.name}")
            Text("核对后保留本次输入，再次保存所选项目。")
        }
    },confirmButton={TextButton(onClick={act{repo.couple.review(p,shown);review=null}},modifier=Modifier.testTag("profile-review-confirm")){Text("已核对")}},
        dismissButton={TextButton(onClick={review=null}){Text("暂不处理")}})}
}
