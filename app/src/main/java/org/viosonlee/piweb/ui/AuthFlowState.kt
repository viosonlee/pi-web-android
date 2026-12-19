package org.viosonlee.piweb.ui

/** メインスレッド専用。開始・操作の前に採番し、古い結果を受理しない。 */
internal class AuthFlowRequests {
    enum class Operation { START, RESPOND, CANCEL }

    private var generation = 0L
    var pending: Operation? = null
        private set

    fun begin(operation: Operation): Long {
        pending = operation
        return ++generation
    }

    fun acceptsPoll(ticket: Long): Boolean = pending == null && ticket == generation

    fun pollTicket(): Long? = generation.takeIf { pending == null }

    fun finish(ticket: Long): Boolean {
        if (ticket != generation || pending == null) return false
        pending = null
        generation++
        return true
    }

    fun invalidate() {
        generation++
        pending = null
    }
}

internal data class AuthPromptIdentity(val flowId: String, val requestId: String)

/** 認証入力を別のフローまたは別のプロンプトに渡さない。 */
internal data class AuthPromptDraft(val identity: AuthPromptIdentity? = null, val text: String = "") {
    fun forPrompt(next: AuthPromptIdentity?): AuthPromptDraft =
        if (identity == next && next != null) this else AuthPromptDraft(next)

    fun edit(target: AuthPromptIdentity, value: String): AuthPromptDraft =
        if (identity == target) copy(text = value) else this

    fun restore(target: AuthPromptIdentity, value: String): AuthPromptDraft =
        if (text.isEmpty()) edit(target, value) else this
}
