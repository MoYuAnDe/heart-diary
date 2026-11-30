package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.LabEngine
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

private class Fixture(val engine: LabEngine = LabEngine()) {
    val state = MutableStateFlow(DiaryPage())
    val events = mutableListOf<String>()
    var flushFailure = false
    var duringFlush: suspend (PageStamp) -> Unit = {}
    var hook: suspend (DiaryPage, Screen, Boolean) -> Unit = { _, _, _ -> }
    var publishFrame: (() -> Boolean)? = null
    var discardFrame: () -> Unit = {}
    val nav: PageNavigation = PageNavigation(engine, state,
        { check(navCurrent(it)); events += "flush"; duringFlush(it); check(!flushFailure) { "PERSIST_FAILED" } },
        { events += "leave" },
        { events += "enter"; state.value = state.value.copy(phase = "READY") },
        { from, target, push, _ -> events += "hook"; hook(from, target, push); publishFrame?.let{PreparedPageFrame(it,discardFrame)} })
    private fun navCurrent(p: PageStamp): Boolean = nav.current(p)
    fun page() = checkNotNull(state.value.stamp)
    suspend fun start(restoreDestination: Boolean = true) =
        nav.start(checkNotNull(engine.state.value.stamp), restoreDestination)
}

fun main() = runBlocking {
    var passed = 0
    suspend fun case(name: String, body: suspend () -> Unit) {
        body(); passed++; println("ok - $name")
    }
    case("startup has no source frame but user navigation from an error page still prepares one") {
        val f=Fixture()
        f.hook={_,_,_->error("No page has been displayed during startup")}
        f.start()
        check("hook" !in f.events)
        f.events.clear()
        f.state.value=f.state.value.copy(phase="FAILED")
        f.hook={from,target,_->check(from.phase=="FAILED"&&target==Screen.NOTIFICATIONS)}
        f.nav.go(f.page(),Screen.NOTIFICATIONS)
        check(f.events==listOf("flush","hook","leave","enter"))
    }
    case("a new launcher task starts on Home with no previous page in its back stack") {
        val engine = LabEngine()
        val previous = Fixture(engine)
        previous.start()
        val calendar = StoryReading(calendar = true, month = "2024-02", day = "2024-02-29")
        previous.nav.go(previous.page(), Screen.STORIES, reading = calendar)
        previous.nav.go(previous.page(), Screen.NOTIFICATIONS, scroll = 91)
        previous.nav.close()

        val recreated = Fixture(engine)
        recreated.start()
        check(recreated.state.value.screen == Screen.NOTIFICATIONS)
        check(recreated.state.value.scroll == 91 && recreated.nav.origins().single().first == Screen.STORIES)
        recreated.nav.close()

        val newTask = Fixture(engine)
        newTask.start(restoreDestination = false)
        check(newTask.state.value.screen == Screen.HOME)
        check(newTask.state.value.scroll == 0 && newTask.nav.origins().isEmpty())
        newTask.nav.go(newTask.page(), Screen.STORIES, reading = StoryReading(calendar = true))
        check(newTask.state.value.reading.day == "2024-02-29")
    }
    case("transition captures only after flush and before the old page is invalidated") {
        val f = Fixture(); f.start(); val before = f.page(); f.events.clear()
        f.hook = { from, target, push ->
            check(from.stamp == before && from.screen == Screen.HOME)
            check(target == Screen.NOTIFICATIONS && push && f.nav.current(before))
            check(f.events == listOf("flush", "hook"))
        }
        f.nav.go(before, Screen.NOTIFICATIONS)
        check(f.events == listOf("flush", "hook", "leave", "enter"))
        check(!f.nav.current(before))
    }
    case("failed persistence neither captures a backdrop nor changes the route") {
        val f = Fixture(); f.start(); val before = f.page(); f.events.clear(); f.flushFailure = true
        check(runCatching { f.nav.go(before, Screen.EDITOR, "missing") }.isFailure)
        check(f.nav.current(before) && f.state.value.screen == Screen.HOME)
        check(f.events == listOf("flush"))
    }
    case("a prepared visual frame publishes only at a successful page commit") {
        val f=Fixture();f.start()
        val before=f.page()
        var published=0
        var discarded=0
        f.discardFrame={discarded++}
        f.publishFrame={
            check(!f.nav.current(before)&&f.events.last()=="leave")
            published++
            true
        }
        check(runCatching { f.nav.go(before,Screen.EDITOR,"missing") }.isFailure)
        check(published==0&&discarded==1)
        val next=Fixture();next.start();next.events.clear()
        next.discardFrame={discarded++}
        next.publishFrame={
            check(next.state.value.screen==Screen.HOME&&next.events.last()=="leave")
            published++
            true
        }
        next.nav.selectTab(next.page(),Screen.OURS)
        check(published==1&&discarded==2&&next.state.value.screen==Screen.OURS&&next.events.last()=="enter")
    }
    case("destination intent is bound after its stamp exists and before loading the child") {
        val f = Fixture(); f.start(); f.events.clear()
        f.nav.go(f.page(), Screen.ALBUM_DETAIL, "photo", onEnter = { next ->
            check(f.nav.current(next) && f.state.value.stamp == next)
            check(f.state.value.screen == Screen.ALBUM_DETAIL && f.state.value.phase == "LOADING")
            check("enter" !in f.events); f.events += "bind"
        })
        check(f.events == listOf("flush", "hook", "leave", "bind", "enter"))
    }
    case("account replacement while capture suspends cannot enter the requested page") {
        coroutineScope {
            val f = Fixture(); f.start(); val before = f.page()
            val captured = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            f.hook = { _, _, _ -> captured.complete(Unit); release.await() }
            val transition = async { runCatching { f.nav.go(before, Screen.NOTIFICATIONS) } }
            captured.await()
            f.engine.state.value = f.engine.state.value.copy(stamp = RequestStamp(accountKey = "ping", scopeNonce = "other"))
            release.complete(Unit)
            check(transition.await().isFailure)
            check(f.state.value.screen == Screen.HOME)
        }
    }
    case("back pops one origin at a time and falls back to home for an empty stack") {
        val f = Fixture(); f.start()
        f.nav.back(f.page())
        check(f.state.value.screen == Screen.HOME && f.nav.origins().isEmpty())
        f.nav.go(f.page(), Screen.NOTES)
        f.nav.back(f.page())
        check(f.state.value.screen == Screen.HOME && f.nav.origins().isEmpty())

        f.nav.go(f.page(), Screen.OURS)
        f.nav.go(f.page(), Screen.ALBUM)
        f.nav.go(f.page(), Screen.ALBUM_DETAIL, "photo")
        f.nav.go(f.page(), Screen.ALBUM_EDITOR, "photo")
        for ((index, parent) in listOf(Screen.ALBUM_DETAIL, Screen.ALBUM, Screen.OURS).withIndex()) {
            f.nav.back(f.page())
            check(f.state.value.screen == parent && f.nav.origins().size == 2 - index)
        }
        f.nav.back(f.page())
        check(f.state.value.screen == Screen.HOME && f.nav.origins().isEmpty())
    }
    case("a duplicate back while closing notes does not flush or return again") {
        coroutineScope {
            val f = Fixture(); f.start()
            f.nav.go(f.page(), Screen.NOTES)
            val notes = f.page()
            val flushing = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            f.events.clear()
            f.duringFlush = { flushing.complete(Unit); release.await() }
            val first = async { f.nav.back(notes) }
            flushing.await()
            val duplicate = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                f.nav.back(notes)
            }
            release.complete(Unit)
            first.await()
            duplicate.await()
            f.nav.back(notes) // The detached page can no longer dismiss another surface.
            check(f.events == listOf("flush", "hook", "leave", "enter"))
            check(f.state.value.screen == Screen.HOME && f.nav.origins().isEmpty())
        }
    }
    case("existing entry save restores the precise month favorite query and card anchor") {
        val f = Fixture(); f.start(); f.engine.drafts["existing"] = 5
        val reading = StoryReading(month = "2024-02", favoritesOnly = true, timelineDay = "2024-02-29")
        f.nav.go(f.page(), Screen.STORIES, reading = reading)
        f.nav.storyPosition(f.page(), "2024-02-29", 74, "entry-existing")
        f.nav.go(f.page(), Screen.EDITOR, "existing")
        f.engine.drafts["existing"] = 6
        f.nav.editorSaved(f.page())
        check(f.state.value.screen == Screen.STORIES)
        check(f.state.value.reading == StoryReadingPolicy.timeline(reading))
        check(f.state.value.scroll == 74 && f.state.value.storyAnchor == "entry-existing")
    }
    case("existing detail edit save returns to that detail with the prior notification route intact") {
        val f = Fixture(); f.start(); f.engine.drafts["existing"] = 5
        f.nav.go(f.page(), Screen.NOTIFICATIONS, filter = "all", scroll = 240)
        f.nav.go(f.page(), Screen.DETAIL, "existing", scroll = 66)
        f.nav.go(f.page(), Screen.EDITOR, "existing")
        f.nav.editorSaved(f.page())
        check(f.state.value.screen == Screen.DETAIL && f.state.value.id == "existing" && f.state.value.scroll == 66)
        check(f.nav.origins().last().first == Screen.NOTIFICATIONS)
        f.nav.back(f.page())
        check(f.state.value.screen == Screen.NOTIFICATIONS && f.state.value.filter == "all" && f.state.value.scroll == 0)
    }
    case("new entry save returns Home even after its first server revision exists") {
        val f = Fixture(); f.start(); f.engine.drafts["new"] = null
        f.nav.go(f.page(), Screen.STORIES, reading = StoryReading(calendar = true, day = "2024-02-29"))
        f.nav.go(f.page(), Screen.EDITOR, "new")
        f.engine.drafts["new"] = 1
        f.nav.editorSaved(f.page())
        check(f.state.value.screen == Screen.HOME && f.nav.origins().isEmpty())
    }
    case("new editor origin survives navigation persistence and recreation after acknowledgement") {
        val engine = LabEngine(); val old = Fixture(engine); old.start(); engine.drafts["new"] = null
        old.nav.go(old.page(), Screen.STORIES, reading = StoryReading(calendar = true, day = "2024-02-29"))
        old.nav.go(old.page(), Screen.EDITOR, "new")
        engine.drafts["new"] = 1; old.nav.close()
        val restored = Fixture(engine); restored.start()
        check(restored.state.value.screen == Screen.EDITOR)
        restored.nav.editorSaved(restored.page())
        check(restored.state.value.screen == Screen.HOME && restored.nav.origins().isEmpty())
    }
    case("existing editor origin and source position survive recreation") {
        val engine = LabEngine(); val old = Fixture(engine); old.start(); engine.drafts["existing"] = 7
        val reading = StoryReading(calendar = true, month = "2024-02", day = "2024-02-29", timelineDay = "2024-02-29")
        old.nav.go(old.page(), Screen.STORIES, reading = reading, scroll = 93, storyAnchor = "entry-existing")
        old.nav.go(old.page(), Screen.EDITOR, "existing"); old.nav.close()
        val restored = Fixture(engine); restored.start(); restored.nav.editorSaved(restored.page())
        check(restored.state.value.screen == Screen.STORIES && restored.state.value.reading == reading)
        check(restored.state.value.scroll == 93 && restored.state.value.storyAnchor == "entry-existing")
    }
    case("a blank diary editor does not reopen after process recreation") {
        val engine = LabEngine(); val old = Fixture(engine); old.start()
        old.nav.go(old.page(), Screen.OURS, scroll = 120)
        engine.drafts["blank"] = null
        old.nav.go(old.page(), Screen.EDITOR, "blank")
        old.nav.close(); engine.drafts.remove("blank")
        val restored = Fixture(engine); restored.start()
        check(restored.state.value.screen == Screen.OURS && restored.state.value.scroll == 120)
    }
    case("closing a new entry restores its origin instead of taking the save-to-Home route") {
        val f = Fixture(); f.start(); f.engine.drafts["new"] = null
        f.nav.go(f.page(), Screen.OURS, scroll = 120)
        f.nav.go(f.page(), Screen.EDITOR, "new"); f.nav.back(f.page())
        check(f.state.value.screen == Screen.OURS && f.state.value.scroll == 120)
    }
    case("failed capture on close preserves the original return target for a retry") {
        val f = Fixture(); f.start(); f.engine.drafts["new"] = null
        f.nav.go(f.page(), Screen.OURS, scroll = 120); f.nav.go(f.page(), Screen.EDITOR, "new")
        f.hook = { _, _, _ -> error("CAPTURE_FAILED") }
        check(runCatching { f.nav.back(f.page()) }.isFailure)
        check(f.state.value.screen == Screen.EDITOR)
        f.hook = { _, _, _ -> }; f.nav.back(f.page())
        check(f.state.value.screen == Screen.OURS && f.state.value.scroll == 120)
    }
    case("reselect preserves month favorites or calendar day without entering again") {
        for (reading in listOf(StoryReading(month = "2024-02", favoritesOnly = true, timelineDay = "2024-02-29"),
            StoryReading(calendar = true, month = "2024-02", day = "2024-02-29", timelineDay = "2024-02-29"))) {
            val f = Fixture(); f.start()
            f.nav.go(f.page(), Screen.STORIES, reading = reading, scroll = 75, storyAnchor = "old-entry")
            val before = f.page(); f.events.clear(); f.nav.reselectTab(before)
            check(f.state.value.reading == StoryReadingPolicy.timeline(reading))
            check(f.state.value.scroll == 0 && f.state.value.storyAnchor == null)
            check(f.nav.current(before)) { "Reselect must keep the active page stamp" }
            check("enter" !in f.events) { "Reselect must not load the page again" }
        }
    }
    case("reselect is restricted to the four actual bottom destinations") {
        val f = Fixture(); f.start(); f.nav.go(f.page(), Screen.NOTIFICATIONS)
        val before = f.page()
        check(runCatching { f.nav.reselectTab(before) }.isFailure)
        check(f.nav.current(before) && f.state.value.screen == Screen.NOTIFICATIONS)
    }
    case("four tab viewports restore independently after rapid switches and recreation") {
        val f=Fixture()
        f.start()
        val stories=StoryReading(month="2024-02",favoritesOnly=true,timelineDay="2024-02-29")
        val calendar=StoryReading(calendar=true,month="2025-03",day="2025-03-14",timelineDay="2025-03-14")
        fun position(scroll:Int,anchor:String?=null){
            val owner=f.page()
            f.nav.readTabViewport={if(it==owner)TabViewport(scroll,anchor)else null}
        }
        position(12)
        f.nav.selectTab(f.page(),Screen.STORIES)
        f.nav.reading(f.page(),stories)
        f.nav.storyFolds(f.page(),"2024-02-29",StoryFolds(undated=true))
        position(23,"entry-row-story")
        f.nav.selectTab(f.page(),Screen.STORIES,calendar=true)
        f.nav.reading(f.page(),calendar)
        f.nav.storyFolds(f.page(),"2025-03-14",StoryFolds(notes=true))
        position(34,"story-calendar")
        f.nav.selectTab(f.page(),Screen.OURS)
        position(45)
        f.nav.selectTab(f.page(),Screen.HOME)
        check(f.state.value.scroll==12)
        f.nav.close()

        val restored=Fixture(f.engine)
        restored.start()
        check(restored.state.value.screen==Screen.HOME&&restored.state.value.scroll==12)
        restored.nav.selectTab(restored.page(),Screen.STORIES)
        check(restored.state.value.let{it.reading==StoryReadingPolicy.timeline(stories)&&it.scroll==23&&it.storyAnchor=="entry-row-story"&&it.storyFolds.undated})
        restored.nav.selectTab(restored.page(),Screen.STORIES,calendar=true)
        check(restored.state.value.let{it.reading==calendar&&it.scroll==34&&it.storyAnchor=="story-calendar"&&it.storyFolds.notes})
        restored.nav.selectTab(restored.page(),Screen.OURS)
        check(restored.state.value.scroll==45)
        restored.nav.selectTab(restored.page(),Screen.HOME)
        val home=restored.page();restored.events.clear()
        restored.nav.selectTab(home,Screen.HOME)
        check(restored.nav.current(home)&&restored.state.value.scroll==0&&restored.state.value.tabReselection==1L)
        check(restored.events.isEmpty())
    }
    case("only committed tab forward and back actions carry motion") {
        val f=Fixture();f.start()
        check(f.state.value.transition==null)
        val home=f.page()
        f.nav.selectTab(home,Screen.OURS)
        check(f.state.value.transition==PageTransition(PageMotion.TAB,home.nonce))
        val ours=f.page()
        f.nav.go(ours,Screen.ALBUM)
        check(f.state.value.transition==PageTransition(PageMotion.FORWARD,ours.nonce))
        val album=f.page()
        f.nav.back(album)
        check(f.state.value.transition==PageTransition(PageMotion.BACK,album.nonce))
        f.nav.go(f.page(),Screen.OURS,push=false)
        check(f.state.value.transition==null)
    }
    case("closing a notification target enters its base once without loading the list") {
        val f = Fixture(); f.start()
        f.nav.go(f.page(), Screen.WISHES, scroll = 184)
        f.nav.go(f.page(), Screen.NOTIFICATIONS, filter = "all", scroll = 260)
        f.nav.go(f.page(), Screen.DETAIL, "entry")
        val captured = mutableListOf<Screen>()
        f.hook = { _, target, push -> check(!push); captured += target }
        f.events.clear(); f.nav.closeNotifications(f.page())
        check(f.state.value.screen == Screen.WISHES && f.state.value.scroll == 184)
        check(captured == listOf(Screen.WISHES) && f.events.count { it == "enter" } == 1)
        check(f.nav.origins().map { it.first } == listOf(Screen.HOME))
    }
    case("closing the notification list restores the exact calendar day and anchor") {
        val f = Fixture(); f.start()
        val reading = StoryReading(calendar = true, month = "2024-02", day = "2024-02-29", timelineDay = "2024-02-29")
        f.nav.go(f.page(), Screen.STORIES, reading = reading, scroll = 83, storyAnchor = "entry-picked")
        f.nav.go(f.page(), Screen.NOTIFICATIONS); f.nav.closeNotifications(f.page())
        check(f.state.value.screen == Screen.STORIES && f.state.value.reading == reading)
        check(f.state.value.scroll == 83 && f.state.value.storyAnchor == "entry-picked")
    }
    case("notification close retains its stack when the current draft flush fails") {
        val f = Fixture(); f.start(); f.nav.go(f.page(), Screen.OURS, scroll = 92)
        f.nav.go(f.page(), Screen.NOTIFICATIONS); f.nav.go(f.page(), Screen.DETAIL, "entry")
        val before = f.page(); f.flushFailure = true
        check(runCatching { f.nav.closeNotifications(before) }.isFailure)
        check(f.nav.current(before) && f.state.value.screen == Screen.DETAIL)
        f.flushFailure = false; f.nav.closeNotifications(before)
        check(f.state.value.screen == Screen.OURS && f.state.value.scroll == 92)
    }
    case("saved return still requires the exact drawn revision account and confirmed receipt") {
        val p = PageStamp(RequestStamp(), "save-nonce")
        val intent = EditorSaveReturn(p, "entry", 4)
        fun accepts(now: PageStamp = p, id: String = "entry", revision: Long = 4, ack: Long? = 4,
            operation: String = "ACK", current: Boolean = true, busy: Boolean = false,
            pending: Boolean = false, photos: Boolean = false) =
            intent.acknowledged(now, id, revision, ack, operation, current, busy, pending, photos)
        check(accepts())
        check(!accepts(p.copy(nonce = "later")))
        check(!accepts(p.copy(scope = p.scope.copy(accountKey = "ping"))))
        check(!accepts(p.copy(scope = p.scope.copy(datasetEpoch = "later"))))
        check(!accepts(id = "other") && !accepts(revision = 5) && !accepts(ack = null))
        check(!accepts(operation = "PENDING") && !accepts(current = false))
        check(!accepts(busy = true) && !accepts(pending = true) && !accepts(photos = true))
    }
    println("$passed navigation cases passed")
}
