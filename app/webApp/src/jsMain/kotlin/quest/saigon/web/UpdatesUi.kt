package quest.saigon.web

import quest.saigon.Limits
import web.html.HTMLElement

private data class UpdateCard(
    val id: String,
    val userId: String,
    val authorName: String,
    val text: String,
)

internal fun updatesSection(host: HTMLElement, endpoint: String): HTMLElement {
    val section = el("section", "updates-section")
    section.appendChild(el("h3", "activity-section-title", text = Town.t("updates")))
    val thread = el("div", "updates-thread")
    thread.setAttribute("role", "log")
    thread.setAttribute("aria-live", "polite")
    val composer = el("div", "updates-composer")
    val input = el("input", "updates-input")
    input.setAttribute("type", "text")
    input.setAttribute("maxlength", Limits.UPDATE_MAX.toString())
    input.setAttribute("placeholder", Town.t("updatePlaceholder"))
    input.setAttribute("aria-label", Town.t("updatePlaceholder"))
    val send = el("button", "primary", text = Town.t("sendUpdate"))
    send.setAttribute("type", "button")
    composer.appendChild(input)
    composer.appendChild(send)
    section.appendChild(thread)
    section.appendChild(composer)

    var updates = emptyList<UpdateCard>()

    fun paint() {
        thread.clear()
        if (updates.isEmpty()) {
            thread.appendChild(el("p", "hint updates-empty", text = Town.t("noUpdates")))
            return
        }
        updates.forEach { update ->
            val bubble = el("div", if (update.userId.isNotBlank() && update.userId == Town.me?.id) "chat-bubble mine" else "chat-bubble")
            if (update.authorName.isNotBlank()) bubble.appendChild(el("strong", "updates-author", text = update.authorName))
            bubble.appendChild(el("p", "chat-text", text = update.text))
            thread.appendChild(bubble)
        }
        thread.asDynamic().scrollTop = thread.asDynamic().scrollHeight
    }

    fun readUpdate(value: dynamic): UpdateCard = UpdateCard(
        id = value.id as? String ?: "",
        userId = value.userId as? String ?: "",
        authorName = value.authorName as? String ?: "",
        text = value.text as? String ?: "",
    )

    fun load() {
        http("GET", endpoint) { status, response ->
            if (status != 200) {
                thread.clear()
                thread.appendChild(el("p", "hint updates-empty", text = Town.t("unavailable")))
                return@http
            }
            val rows = parseJson(response).updates
            updates = (0 until (rows.length as Int)).map { readUpdate(rows[it]) }
            paint()
        }
    }

    fun submit() {
        if (Town.me == null) {
            showAuthDialog(host, onSuccess = { send.asDynamic().click() })
            return
        }
        val text = (input.asDynamic().value as? String).orEmpty().trim()
        if (text.isEmpty() || text.length > Limits.UPDATE_MAX) return
        send.setAttribute("disabled", "disabled")
        val payload = js("({})")
        payload.text = text
        http("POST", endpoint, jsonStringify(payload)) { status, response ->
            send.removeAttribute("disabled")
            if (status != 201) {
                toast(host, errorText(response, status))
                return@http
            }
            updates = (updates + readUpdate(parseJson(response))).takeLast(Limits.UPDATE_PAGE_SIZE)
            input.asDynamic().value = ""
            paint()
        }
    }

    send.onClick { submit() }
    input.asDynamic().addEventListener("keydown", { event: dynamic ->
        if (event.key == "Enter") {
            event.preventDefault()
            submit()
        }
    })
    paint()
    load()
    return section
}