package cn.heartdiary.m1.lab.data

import org.json.JSONObject

private fun mutation(id: String) = JSONObject().put("mutationId", id)
private fun remote(id: String, seq: Long) = mutation(id).put("seq", seq)

fun main() {
    val live = DraftLedger()
    live.next = mutation("A")
    check(live.promote()?.getString("mutationId") == "A")
    live.next = mutation("B").put("parentMutationId", "A")

    // Reopening after process death preserves A's request and the unsent B independently.
    val reopened = DraftLedger(JSONObject(live.value.toString()))
    check(reopened.promote()?.getString("mutationId") == "A")
    reopened.observe(remote("newer", 12))
    reopened.acknowledge("A", remote("older", 11))
    check(reopened.remote?.getString("mutationId") == "newer")
    check(reopened.sending == null)
    check(reopened.localHead?.getString("mutationId") == "A")
    check(reopened.next?.getString("mutationId") == "B")
    check(reopened.promote()?.getString("parentMutationId") == "A")
    reopened.acknowledge("A", remote("newer", 12))
    check(reopened.sending?.getString("mutationId") == "B")

    val hidden = DraftLedger()
    hidden.next = mutation("A")
    hidden.promote()
    hidden.hide()
    check(hidden.promote() == null)
    hidden.acknowledge("A", remote("A", 1))
    check(hidden.hidden == "A")
    hidden.observe(remote("B", 2))
    check(hidden.remote?.getString("mutationId") != hidden.hidden)
    println("Private draft ledger checks passed")
}
