package cn.heartdiary.m1.lab.data

private var count=0
private var failures=0
private fun test(name:String,action:()->Unit){count++;try{action();println("ok $count - $name")}catch(e:Throwable){failures++;println("not ok $count - $name: ${e.message}")}}
private fun refused(action:()->Unit){var rejected=false;try{action()}catch(_:IllegalStateException){rejected=true};check(rejected){"stale displayed confirmation accepted"}}
fun main(){
 val shown=ChangeVersion("entry-A",7,3,"shown fields and ordered photos")
 test("delete cannot adopt unseen revision 8"){refused{revisionForChange(shown,shown.copy(revision=8,content="unseen edit"))}}
 test("another entry cannot supply confirmation authority"){refused{revisionForChange(shown,shown.copy(entryId="entry-B"))}}
 test("unseen relationship order cannot supply confirmation authority"){refused{revisionForChange(shown,shown.copy(orderRevision=4))}}
 test("changed displayed content cannot be silently adopted"){refused{revisionForChange(shown,shown.copy(content="other content"))}}
 val historical=shown.copy(historyId="history-2",historySnapshot="immutable snapshot two")
 test("historical restore refuses unseen current revision"){refused{revisionForChange(historical,historical.copy(revision=8))}}
 test("historical restore cannot substitute another snapshot"){refused{revisionForChange(historical,historical.copy(historySnapshot="snapshot three"))}}
 test("historical restore cannot substitute another history id"){refused{revisionForChange(historical,historical.copy(historyId="history-3"))}}
 test("fresh explicit confirmation of revision 8 is valid"){val fresh=shown.copy(revision=8,content="newly displayed");check(revisionForChange(fresh,fresh)==8L)}
 test("same displayed version remains valid on preparation retry"){repeat(2){check(revisionForChange(shown,shown)==7L)}}
 test("selected historical version can be confirmed"){check(revisionForChange(historical,historical)==7L)}
 println("1..$count");if(failures!=0)throw IllegalStateException("$failures/$count pure confirmation checks failed")
}
