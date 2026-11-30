package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SitesDraftDecisionControllerTest {
    private class Fixture(editor: Boolean = true) {
        var page = SitesDraftDecisionPage(PageStamp(RequestStamp("peng", "draft-test", 1, "scope", "epoch")),
            if (editor) Screen.EDITOR else Screen.HOME, "READY", false,
            if (editor) "draft-1" else null, editor, editor, false)
        var visible = true
        var dirty = false
        var allowed = SitesDraftDeleteCheck(true)
        var deleteResult = true
        var candidates = listOf<String>()
        val actions = mutableListOf<suspend () -> Unit>()
        val events = mutableListOf<String>()
        var afterPrepare: () -> Unit = {}
        var afterCandidates: () -> Unit = {}
        var afterDelete: () -> Unit = {}
        var accepted: PageStamp? = null
        var deletedWith: PageStamp? = null
        var acceptedDate: String? = "unset"
        val controller = SitesDraftDecisionController(
            dispatch = { actions += it }, visible = { visible }, page = { page },
            current = { p ->
                val a = p.scope; val b = page.stamp.scope
                p.nonce == page.stamp.nonce && a.accountKey == b.accountKey && a.deviceId == b.deviceId &&
                    a.sessionGeneration == b.sessionGeneration && a.scopeNonce == b.scopeNonce &&
                    a.datasetEpoch == b.datasetEpoch && (a.mediaGeneration == null || a.mediaGeneration == b.mediaGeneration)
            }, isDirty = { dirty },
            prepare = { events += "flush"; afterPrepare() },
            candidates = { events += "candidates"; afterCandidates(); candidates },
            deletion = { _, _ -> events += "eligibility"; allowed },
            delete = { stamp, _ ->
                events += "delete"
                deletedWith = stamp
                if (deleteResult) page = page.copy(stamp = PageStamp(page.stamp.scope.copy(mediaGeneration = "after-delete")))
                afterDelete()
                deleteResult
            },
            close = { accepted = it; events += "close" },
            create = { stamp, date -> accepted = stamp; acceptedDate = date; events += "create" },
            resume = { stamp, id -> accepted = stamp; events += "resume:$id" },
            checkSave = { stamp, id -> accepted = stamp; events += "check:$id" },
        )
        fun run() = runBlocking { actions.removeAt(0).invoke() }
        fun closePrompt() { dirty = true; controller.requestClose(); run(); assertEquals(SitesDraftDecisionKind.CLOSE, controller.state.value.prompt?.kind) }
        fun resumePrompt() { candidates = listOf("draft-2"); controller.requestCreate("2026-11-16"); run(); assertEquals(SitesDraftDecisionKind.RESUME, controller.state.value.prompt?.kind) }
    }

    @Test fun checkingBlockedDraftUsesOnlyTheCheckAction() {
        val f = Fixture()
        f.allowed = SitesDraftDeleteCheck(false, "草稿未删除", canCheckSave = true)
        f.closePrompt(); f.events.clear()
        f.controller.checkSaveResult(); f.run()
        assertEquals(listOf("flush", "eligibility", "check:draft-1"), f.events)
        assertNull(f.deletedWith)
        assertNull(f.controller.state.value.prompt)
    }

    @Test fun changedDraftEligibilityDoesNotOpenAnUnavailableCheck() {
        val f = Fixture(editor = false)
        f.allowed = SitesDraftDeleteCheck(false, "草稿未删除", canCheckSave = true)
        f.resumePrompt(); f.events.clear()
        f.allowed = SitesDraftDeleteCheck(false, "暂时无法检查")
        f.controller.checkSaveResult(); f.run()
        assertEquals(listOf("candidates", "eligibility"), f.events)
        assertFalse(f.controller.state.value.prompt!!.canCheckSave)
        assertNull(f.accepted)
    }

    @Test fun closeWaitsForTheLastPersistedInputBeforeReadingDirtyState() {
        val f = Fixture()
        f.afterPrepare = {
            f.dirty = true
            f.page = f.page.copy(stamp = f.page.stamp.copy(scope = f.page.stamp.scope.copy(draftRevision = 2)))
        }
        f.controller.requestClose()
        assertTrue(f.events.isEmpty())
        f.run()
        assertEquals(listOf("flush", "eligibility"), f.events)
        assertEquals(SitesDraftDecisionKind.CLOSE, f.controller.state.value.prompt?.kind)
        assertEquals(f.page.stamp, f.controller.state.value.prompt?.owner?.stamp)
        assertNull(f.accepted)
    }

    @Test fun discardingAfterAnotherDurableInputUsesTheUpdatedSamePageStamp() {
        val f = Fixture(); f.closePrompt()
        f.afterPrepare = { f.page = f.page.copy(stamp = f.page.stamp.copy(scope = f.page.stamp.scope.copy(draftRevision = 3))) }
        val expected = f.page.stamp.copy(scope = f.page.stamp.scope.copy(draftRevision = 3))
        f.controller.discard(); f.run()
        assertEquals(expected, f.deletedWith)
        assertEquals(f.page.stamp, f.accepted)
    }

    @Test fun anInputFlushThatChangesMediaGenerationCannotApproveTheOldDecision() {
        val f = Fixture(); f.closePrompt(); f.events.clear()
        f.afterPrepare = { f.page = f.page.copy(stamp = f.page.stamp.copy(scope = f.page.stamp.scope.copy(mediaGeneration = "unrelated"))) }
        f.controller.discard(); f.run()
        assertEquals(listOf("flush"), f.events)
        assertNull(f.accepted); assertNull(f.deletedWith)
    }

    @Test fun cleanBlankNewDraftIsAtomicallyRemovedAndClosesWithTheFreshStamp() {
        val f = Fixture(); val original = f.page.stamp
        f.controller.requestClose(); f.run()
        assertEquals(listOf("flush", "eligibility", "delete", "close"), f.events)
        assertNotEquals(original, f.accepted)
        assertEquals(f.page.stamp, f.accepted)
        assertNull(f.controller.state.value.prompt)
    }

    @Test fun cleanPublishedDiaryClosesWithoutDeletingItsLocalOrSharedCopy() {
        val f = Fixture(); f.page = f.page.copy(newDraft = false)
        f.controller.requestClose(); f.run()
        assertEquals(listOf("flush", "close"), f.events)
        assertEquals(f.page.stamp, f.accepted)
    }

    @Test fun blankDraftWithAnUncertainOperationStaysOpenAndIsNeverDiscarded() {
        val f = Fixture(); f.allowed = SitesDraftDeleteCheck(false, "保存结果尚未确认")
        f.controller.requestClose(); f.run()
        assertEquals(listOf("flush", "eligibility"), f.events)
        assertEquals("保存结果尚未确认", f.controller.state.value.prompt?.message)
        assertFalse(checkNotNull(f.controller.state.value.prompt).canDelete)
        assertNull(f.accepted)
    }

    @Test fun persistenceFailureNeverCreatesAClosingDecisionOrLosesTheInput() {
        val f = Fixture(); f.afterPrepare = { error("EDITOR_INPUT_NOT_DURABLE") }
        f.controller.requestClose()
        try { f.run(); fail("Persistence failure must remain a failure") } catch (_: IllegalStateException) { }
        assertEquals(listOf("flush"), f.events)
        assertNull(f.accepted)
        assertNull(f.controller.state.value.prompt)
        assertFalse(f.controller.busy)
    }

    @Test fun busyOrUnresolvedPhotoSelectionCannotBeForcedOutOfTheEditor() {
        for (busy in listOf(true, false)) {
            val f = Fixture(); f.page = f.page.copy(busy = busy, pendingSelection = !busy)
            f.controller.requestClose(); f.run()
            assertTrue(f.events.isEmpty()); assertNull(f.accepted)
        }
    }

    @Test fun laterPersistsAgainAndKeepsTheDraftWithoutSubmittingOrDeletingIt() {
        val f = Fixture(); f.closePrompt(); f.events.clear()
        f.controller.keepForLater(); f.run()
        assertEquals(listOf("flush", "close"), f.events)
        assertNull(f.controller.state.value.prompt)
    }

    @Test fun changedDeletionEligibilityIsRecheckedBeforeDiscard() {
        val f = Fixture(); f.closePrompt(); f.events.clear()
        f.allowed = SitesDraftDeleteCheck(false, "原请求仍待核对")
        f.controller.discard(); f.run()
        assertEquals(listOf("flush", "eligibility"), f.events)
        assertEquals("原请求仍待核对", f.controller.state.value.prompt?.message)
        assertNull(f.accepted)
    }

    @Test fun atomicDeletionRefusalKeepsTheDecisionAndDoesNotClose() {
        val f = Fixture(); f.closePrompt(); f.events.clear(); f.deleteResult = false
        f.controller.discard(); f.run()
        assertEquals(listOf("flush", "eligibility", "delete"), f.events)
        assertNotNull(f.controller.state.value.prompt)
        assertNull(f.accepted)
    }

    @Test fun confirmedDiscardClosesOnlyWithTheStampAdoptedAfterDeletion() {
        val f = Fixture(); f.closePrompt(); val original = f.page.stamp
        f.controller.discard(); f.run()
        assertEquals(f.page.stamp, f.accepted)
        assertNotEquals(original, f.accepted)
        assertNull(f.controller.state.value.prompt)
    }

    @Test fun deletionCompletingAfterAccountReplacementCannotCloseTheNewAccountPage() {
        val f = Fixture(); f.closePrompt()
        f.afterDelete = { f.page = f.page.copy(stamp = PageStamp(f.page.stamp.scope.copy(accountKey = "ping", scopeNonce = "other"))) }
        f.controller.discard(); f.run()
        assertNull(f.accepted)
    }

    @Test fun stalePromptCannotDeleteOrResumeOnAnotherPage() {
        val f = Fixture(); f.closePrompt(); f.events.clear()
        f.page = f.page.copy(stamp = PageStamp(f.page.stamp.scope), screen = Screen.HOME, id = null)
        f.controller.discard(); f.run()
        assertTrue(f.events.isEmpty()); assertNull(f.accepted)
        assertNull(f.controller.state.value.prompt)
    }

    @Test fun continuingTheCurrentEditorOrCancellingResumeDoesNotMutateStorage() {
        val f = Fixture(); f.closePrompt(); f.events.clear(); f.controller.cancel()
        assertTrue(f.events.isEmpty()); assertNull(f.controller.state.value.prompt)
        val resume = Fixture(false); resume.resumePrompt(); resume.events.clear(); resume.controller.cancel()
        assertTrue(resume.events.isEmpty()); assertNull(resume.controller.state.value.prompt)
    }

    @Test fun newWithoutAContinuableDraftPassesTheExplicitDateOrDefaultNullUnchanged() {
        for (date in listOf(null, "2026-11-16")) {
            val f = Fixture(false); f.controller.requestCreate(date); f.run()
            assertEquals(listOf("candidates", "create"), f.events)
            assertEquals(date, f.acceptedDate)
            assertEquals(f.page.stamp, f.accepted)
        }
    }

    @Test fun resumeRechecksTheCandidateAndOpensItWithoutDeletingAnything() {
        val f = Fixture(false); f.resumePrompt(); f.events.clear()
        f.controller.resume(); f.run()
        assertEquals(listOf("candidates", "resume:draft-2"), f.events)
        assertEquals(f.page.stamp, f.accepted)
    }

    @Test fun aDraftThatBecamePublishedOrPendingCannotBeResumedOrRestartedFromAnOldPrompt() {
        for (restart in listOf(true, false)) {
            val f = Fixture(false); f.resumePrompt(); f.events.clear(); f.candidates = emptyList()
            if (restart) f.controller.restart() else f.controller.resume()
            f.run()
            assertEquals(listOf("candidates"), f.events)
            assertNull(f.accepted)
            assertFalse(checkNotNull(f.controller.state.value.prompt).canDelete)
        }
    }

    @Test fun restartDeletesOnlyTheChosenUnpublishedDraftAndUsesTheFreshStampAndDate() {
        val f = Fixture(false); f.resumePrompt(); f.events.clear(); val original = f.page.stamp
        f.controller.restart(); f.run()
        assertEquals(listOf("candidates", "eligibility", "delete", "create"), f.events)
        assertNotEquals(original, f.accepted)
        assertEquals(f.page.stamp, f.accepted)
        assertEquals("2026-11-16", f.acceptedDate)
    }

    @Test fun accountChangeWhileReadingDraftCandidatesCannotCreateOrPromptOnTheNewAccount() {
        val f = Fixture(false)
        f.afterCandidates = { f.page = f.page.copy(stamp = PageStamp(f.page.stamp.scope.copy(scopeNonce = "new-session"))) }
        f.controller.requestCreate(); f.run()
        assertEquals(listOf("candidates"), f.events)
        assertNull(f.accepted); assertNull(f.controller.state.value.prompt)
    }

    @Test fun aRejectedDispatchDoesNotLeaveTheControllerPermanentlyBusy() {
        val f = Fixture(); f.controller.requestClose()
        assertFalse(f.controller.busy)
        f.actions.clear()
        f.controller.requestClose(); f.run()
        assertNotNull(f.accepted)
        assertFalse(f.controller.busy)
    }

    @Test fun aPrivacyGateClosingAfterDispatchKeepsTheDecisionAndDoesNotDelete() {
        val f = Fixture(); f.closePrompt(); f.events.clear()
        f.controller.discard(); f.visible = false; f.run()
        assertTrue(f.events.isEmpty()); assertNull(f.accepted)
        assertNotNull(f.controller.state.value.prompt)
        assertFalse(f.controller.busy)
    }
}
