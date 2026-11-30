package cn.heartdiary.m1.lab.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

internal enum class SitesTab(val title:String,val icon:String) {
    HOME("首页","sites-home"), STORIES("故事","sites-book"),
    CALENDAR("日历","sites-calendar"), OURS("我们的","sites-users")
}

/** Reading pages place the actual brand header inside their own scroll container. */
internal val LocalSitesBrandHeader=staticCompositionLocalOf<@Composable (Dp)->Unit>{ { _ -> } }
internal val LocalSitesSheetCompact=staticCompositionLocalOf{false}

@Composable internal fun RegisterSitesTabViewport(repo:DiaryScreenModel,p:PageStamp,read:()->TabViewport?){
    val currentRead by rememberUpdatedState(read)
    DisposableEffect(repo,p){
        val unbind=repo.bindTabViewport{owner->if(owner==p)currentRead()else null}
        onDispose(unbind)
    }
}

@Composable internal fun rememberSitesTabScroll(repo:DiaryScreenModel,p:PageStamp,page:DiaryPage):androidx.compose.foundation.ScrollState {
    val scroll=rememberScrollState(page.scroll)
    val savedPosition=remember(p.nonce){page.scroll}
    var restoring by remember(p.nonce){mutableStateOf(savedPosition>0)}
    var appliedReselection by remember(p.nonce){mutableLongStateOf(0)}
    RegisterSitesTabViewport(repo,p){
        when {
            repo.state.value.tabReselection!=appliedReselection -> TabViewport(0)
            restoring -> null
            else -> TabViewport(scroll.value)
        }
    }
    LaunchedEffect(p.nonce,scroll){
        if(!restoring)return@LaunchedEffect
        // The loading shell can be shorter than a saved Home viewport.
        snapshotFlow{!restoring||scroll.isScrollInProgress||scroll.maxValue in savedPosition until Int.MAX_VALUE}.first{it}
        if(restoring&&!scroll.isScrollInProgress&&repo.current(p))scroll.scrollTo(savedPosition)
        restoring=false
    }
    LaunchedEffect(p.nonce,page.tabReselection){
        if(page.tabReselection>0&&repo.current(p)){
            restoring=false
            scroll.scrollTo(0)
            appliedReselection=page.tabReselection
        }
    }
    LaunchedEffect(repo,p.nonce,scroll){
        snapshotFlow{scroll.value.takeUnless{restoring}}.collectLatest{position->
            if(position==null)return@collectLatest
            delay(140)
            if(repo.current(p)&&repo.state.value.scroll!=position)repo.scroll(p,position)
        }
    }
    return scroll
}

internal fun sitesParentTab(screen:Screen,reading:StoryReading,previous:SitesTab):SitesTab = when(screen) {
    Screen.HOME -> SitesTab.HOME
    Screen.STORIES -> if(reading.calendar) SitesTab.CALENDAR else SitesTab.STORIES
    Screen.OURS,Screen.QUESTIONS,Screen.QUESTION_DAY,Screen.WISHES,Screen.WISH_EDITOR,
    Screen.EVENTS,Screen.EVENT_EDITOR,Screen.ALBUM,Screen.ALBUM_DETAIL,Screen.ALBUM_EDITOR,Screen.FOOTPRINTS,Screen.FOOTPRINT_CITY,
    Screen.SUGGESTIONS,Screen.SUGGESTION_EDITOR,Screen.PROFILE,Screen.ABOUT,
    Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY,Screen.MONTHLY_EDITOR,
    Screen.DRAFTS,Screen.TRASH,Screen.CONFLICTS -> SitesTab.OURS
    else -> previous
}

/** The persisted return stack also identifies the selected tab after recreation. */
internal fun sitesNavigationTab(screen:Screen,reading:StoryReading,origins:List<Pair<Screen,StoryReading>>):SitesTab =
    sitesParentTab(screen,reading,origins.fold(SitesTab.HOME){tab,(parent,view)->sitesParentTab(parent,view,tab)})

/** Shared Sites section introduction; callers own horizontal gutters. */
@Composable internal fun SitesSectionHeading(
    eyebrow:String,title:String,subtitle:String="把平凡的日子，过成我们喜欢的样子。"
) {
    Column(Modifier.fillMaxWidth().padding(top=24.dp,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(eyebrow,style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.4.sp),color=DiaryMeta)
        Text(title,style=MaterialTheme.typography.headlineLarge.copy(letterSpacing=.2.sp))
        if(subtitle.isNotBlank())Text(subtitle,style=MaterialTheme.typography.bodyMedium,color=DiaryMeta)
    }
}

/** Four destinations plus one creation action, never five competing content tabs. */
@Composable internal fun SitesBottomNavigation(
    selected:SitesTab,
    onSelect:(SitesTab)->Unit,
    onCreate:()->Unit,
    onCreateBounds:((Rect)->Unit)?=null,
) {
    Surface(color=DiaryPaper.copy(alpha=.96f),tonalElevation=0.dp) {
        Column {
            HorizontalDivider(color=DiaryNavBorder)
            Row(Modifier.fillMaxWidth().heightIn(min=70.dp).padding(horizontal=10.dp,vertical=9.dp)
                .selectableGroup().testTag("sites-bottom-navigation"),
                horizontalArrangement=Arrangement.SpaceAround,verticalAlignment=Alignment.CenterVertically) {
                @Composable fun Destination(tab:SitesTab) {
                    val chosen=tab==selected
                    val color by animateColorAsState(if(chosen)DiaryRose else DiaryNavIdle,MotionTokens.icon(),label="tab selection")
                    Column(Modifier.widthIn(min=50.dp).heightIn(min=48.dp)
                        .selectable(chosen,role=Role.Tab,onClick={onSelect(tab)})
                        .semantics{contentDescription=tab.title}.testTag("nav-${tab.name.lowercase()}"),
                        verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                        DiaryIcon(tab.icon,tint=color,size=21.dp)
                        Spacer(Modifier.height(4.dp))
                        Text(tab.title,color=color,
                            style=MaterialTheme.typography.labelSmall)
                    }
                }
                Destination(SitesTab.HOME)
                Destination(SitesTab.STORIES)
                Box(contentAlignment=Alignment.Center) {
                    val interactions=remember{MutableInteractionSource()}
                    Surface(onClick=onCreate,color=DiaryRose,contentColor=DiaryPaper,
                        interactionSource=interactions,
                        shape=RoundedCornerShape(16.dp),modifier=Modifier.size(52.dp,48.dp)
                            .onGloballyPositioned { onCreateBounds?.invoke(it.boundsInRoot()) }
                            .sitesPressFeedback(interactions,pressedScale=.92f)
                            .testTag("nav-create").semantics{contentDescription="记录今天的心动"}) {
                        Box(contentAlignment=Alignment.Center){DiaryIcon("plus",size=21.dp)}
                    }
                }
                Destination(SitesTab.CALENDAR)
                Destination(SitesTab.OURS)
            }
        }
    }
}

/** Read-only backdrop: no stale repository is composed behind an active editor. */
@Composable internal fun SitesEditorBackdrop(previous:SitesTab) {
    LocalSitesBackdrop.current()
}

/** A sheet in the activity window keeps form state and photo launchers alive under
 * MainActivity's opaque privacy gate. Closing still waits for the repository flush. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SitesEditorSheet(
    previous:SitesTab,
    onClose:()->Unit,
    editing:Boolean=false,
    interactive:Boolean=true,
    buttonBounds:Rect?=null,
    motionReady:Boolean=true,
    onPanelBounds:(Rect?)->Unit={},
    record:Modifier=Modifier,
    content:@Composable ColumnScope.()->Unit,
) {
    val close by rememberUpdatedState(onClose)
    val density=LocalDensity.current
    val state=remember(density){SheetState(skipPartiallyExpanded=true,density=density,
        initialValue=SheetValue.Expanded,skipHiddenState=false,confirmValueChange={target->
            when(target){SheetValue.Expanded->true;SheetValue.PartiallyExpanded->false;SheetValue.Hidden->{close();false}}
        })}
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val compact=maxHeight<420.dp
    // MainActivity already consumes system insets. Include the 12dp handle in the 92% cap.
    val bodyHeight=(minOf(maxHeight*.92f,maxHeight-20.dp)-20.dp).coerceAtLeast(0.dp)
    @Composable fun EditorContent() {
        CompositionLocalProvider(LocalSitesSheetCompact provides compact) {
        Column(Modifier.fillMaxWidth().height(bodyHeight).testTag("sites-entry-sheet")) {
            Box(Modifier.fillMaxWidth().testTag("editor-heading")) {
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=if(compact)8.dp else 16.dp)) {
                    Text(if(editing)"编辑这一刻"else"留住这一刻",Modifier.padding(end=32.dp),style=MaterialTheme.typography.titleLarge.copy(letterSpacing=.5.sp))
                    if(!compact&&!editing)Text("不必写得很好，真实就足够。",Modifier.padding(top=8.dp),
                        style=MaterialTheme.typography.bodyMedium,color=DiaryMeta)
                }
                IconButton(onClick=onClose,enabled=interactive,
                    modifier=Modifier.align(Alignment.TopEnd).offset(x=(-11).dp,y=if(compact)0.dp else 10.dp)
                        .size(48.dp).testTag("editor-close")){
                    DiaryIcon("close","关闭编辑",size=20.dp,tint=DiaryCancel)
                }
            }
            content()
        }
        }
    }
    if (buttonBounds != null) {
        SitesMotionEditorSurface(buttonBounds,bodyHeight+20.dp,motionReady,interactive,onClose,onPanelBounds,record,
            backdrop={SitesEditorBackdrop(previous)}) { EditorContent() }
    } else BottomSheetScaffold(modifier=Modifier.fillMaxSize(),
        scaffoldState=rememberBottomSheetScaffoldState(bottomSheetState=state),sheetPeekHeight=0.dp,sheetSwipeEnabled=false,
        sheetContainerColor=DiaryPaper,sheetContentColor=DiaryInk,sheetTonalElevation=0.dp,
        sheetShadowElevation=4.dp,sheetShape=RoundedCornerShape(topStart=24.dp,topEnd=24.dp),
        sheetDragHandle={SitesSheetHandle(interactive,"editor-drag-handle",onClose)},sheetContent={EditorContent()}) {
        Box(Modifier.fillMaxSize()) {
            SitesEditorBackdrop(previous)
            Box(Modifier.fillMaxSize().background(DiaryOverlay)
                .clickable(enabled=interactive,onClick=onClose).semantics{contentDescription="关闭编辑，保留草稿"})
        }
    }
    }
}
