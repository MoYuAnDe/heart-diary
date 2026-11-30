package cn.heartdiary.m1.lab

import android.content.Context
import cn.heartdiary.m1.lab.auth.ContentProtection
import cn.heartdiary.m1.lab.auth.ScopeFence
import cn.heartdiary.m1.lab.auth.SessionStore
import cn.heartdiary.m1.lab.data.DraftRepository
import cn.heartdiary.m1.lab.data.EntryRepository
import cn.heartdiary.m1.lab.data.LabDatabase
import cn.heartdiary.m1.lab.media.MediaFiles
import cn.heartdiary.m1.lab.sync.LabApi
import cn.heartdiary.m1.lab.sync.SubmissionScheduler

/** Constructed once by the process engine. All coordinators share these instances. */
internal class AppDependencies(private val context:Context) {
 val database=LabDatabase.open(context)
 val protection=ContentProtection()
 val sessions=SessionStore(database,protection)
 val api=LabApi()
 val drafts=DraftRepository(database,protection)
 val entries=EntryRepository(database,protection)
 val fence=ScopeFence(database)
 val scheduler=SubmissionScheduler(context)

 val mediaFiles=MediaFiles(context,protection)
}
