package cn.heartdiary.m1.lab.data

import org.json.JSONObject
import kotlin.reflect.KProperty

/** The next edit may be replaced until promoted. A promoted mutation is immutable until acknowledged. */
internal class DraftLedger(val value: JSONObject = JSONObject()) {
    var next: JSONObject? by JsonSlot("next")
    var sending: JSONObject? by JsonSlot("sending")
        private set
    var remote: JSONObject? by JsonSlot("remote")
        private set
    var localHead: JSONObject? by JsonSlot("localHead")
        private set
    var applied: String?
        get() = string("applied")
        private set(id) { value.put("applied", id) }
    var hidden: String?
        get() = string("hidden")
        private set(id) { value.put("hidden", id) }
    var blocked: Boolean
        get() = value.optBoolean("blocked")
        set(blocked) { if (blocked) value.put("blocked", true) else value.remove("blocked") }
    private var hiddenSending: String?
        get() = string("hiddenSending")
        set(id) { value.put("hiddenSending", id) }

    private fun string(name: String): String? = if (value.isNull(name)) null else value.getString(name)
    private inner class JsonSlot(private val name: String) {
        operator fun getValue(ledger: DraftLedger, property: KProperty<*>): JSONObject? = value.optJSONObject(name)
        operator fun setValue(ledger: DraftLedger, property: KProperty<*>, row: JSONObject?) { value.put(name, row) }
    }

    fun promote(): JSONObject? {
        if (sending == null && next != null) {
            sending = next
            next = null
        }
        return sending
    }

    fun observe(row: JSONObject) {
        if (row.getLong("seq") <= (remote?.getLong("seq") ?: 0)) return
        remote = row
        if (row.getString("mutationId") == hiddenSending) hidden = hiddenSending
    }

    fun acknowledge(sentId: String, winner: JSONObject) {
        observe(winner)
        val sent = sending?.takeIf { it.getString("mutationId") == sentId } ?: return
        if (hiddenSending != sentId) localHead = sent
        hiddenSending = null
        sending = null
    }

    fun markApplied(id: String) {
        applied = id
        if (localHead?.getString("mutationId") != id) localHead = null
    }

    fun hide() {
        hidden = remote?.getString("mutationId") ?: applied
        hiddenSending = sending?.getString("mutationId") ?: hiddenSending
        sending = null
        localHead = null
        next = null
        blocked = false
    }

    fun clearHidden() {
        hidden = null
        hiddenSending = null
    }

    fun discardInvalidPending(invalid: (JSONObject) -> Boolean): Boolean {
        val invalidSending = sending?.let(invalid) == true
        val invalidNext = next?.let(invalid) == true
        if (invalidSending) sending = null
        if (invalidNext) next = null
        return invalidSending || invalidNext
    }
}
