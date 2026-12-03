package quest.saigon.web

import quest.saigon.CurrentStatusDuration
import quest.saigon.Limits
import quest.saigon.balancedTwoLineText
import quest.saigon.shared.js.JsSharedHolder
import quest.saigon.shared.js.launchAction
import quest.saigon.shared.js.observeState
import quest.saigon.shared.model.CurrentStatusDto
import quest.saigon.shared.store.CurrentStatusStore
import web.html.HTMLElement
import web.window.window

private var statusFeedObserver: (() -> Unit)? = null
private var statusScrollTimer: dynamic = null

internal fun currentStatusRow(host: HTMLElement, router: HistoryRouter): HTMLElement {
    val section = el("div", "feed-status-section")
    val viewport = el("div", "current-status-scroll")
    val track = el("div", "current-status-track")
    val summaryButton = eventsSummaryButton(router)
    viewport.appendChild(track)
    section.appendChild(viewport)
    val statusStore = JsSharedHolder.client.currentStatuses
    var paused = false
    viewport.asDynamic().addEventListener("pointerenter", { _: dynamic -> paused = true })
    viewport.asDynamic().addEventListener("pointerleave", { _: dynamic -> paused = false })
    viewport.asDynamic().addEventListener("pointerdown", { _: dynamic -> paused = true })
    viewport.asDynamic().addEventListener("pointerup", { _: dynamic -> paused = false })
    viewport.asDynamic().addEventListener("touchstart", { _: dynamic -> paused = true }, js("({passive:true})"))
    viewport.asDynamic().addEventListener("touchend", { _: dynamic -> paused = false }, js("({passive:true})"))
    viewport.asDynamic().addEventListener("wheel", { _: dynamic ->
        paused = true
        window.asDynamic().setTimeout({ paused = false }, 1000)
    })

    fun paint(statuses: List<CurrentStatusDto>) {
        track.clear()
        track.appendChild(summaryButton)
        track.appendChild(addCurrentStatusPill(host))
        statuses.forEach { status -> track.appendChild(currentStatusPill(host, router, status)) }
        if (statusScrollTimer != null) window.asDynamic().clearInterval(statusScrollTimer)
        statusScrollTimer = window.asDynamic().setInterval({
            if (paused) return@setInterval
            val page = num(viewport.asDynamic().clientWidth)
            val maxScroll = num(viewport.asDynamic().scrollWidth) - page
            if (page <= 0.0 || maxScroll <= 0.0) return@setInterval
            val next = num(viewport.asDynamic().scrollLeft) + page / 600.0
            viewport.asDynamic().scrollLeft = minOf(next, maxScroll)
        }, 100)
    }

    statusFeedObserver?.invoke()
    statusFeedObserver = observeState(JsSharedHolder.scope, statusStore.state) { state -> paint(state.statuses) }
    statusStore.loadFeed()
    return section
}

internal fun clearCurrentStatusFeed() {
    statusFeedObserver?.invoke()
    statusFeedObserver = null
    if (statusScrollTimer != null) window.asDynamic().clearInterval(statusScrollTimer)
    statusScrollTimer = null
}

internal fun currentStatusesSettings(host: HTMLElement): HTMLElement {
    val section = el("section", "current-status-settings")
    section.appendChild(el("h3", text = Town.t("currentStatusTitle")))
    val list = el("div", "current-status-settings-list")
    section.appendChild(list)

    fun load() {
        list.clear()
        http("GET", "/api/me/statuses") { status, body ->
            if (status != 200) {
                list.appendChild(el("p", "hint", text = errorText(body, status)))
                return@http
            }
            val statuses = parseJson(body).statuses
            val count = statuses.length as Int
            if (count == 0) {
                list.appendChild(el("p", "hint", text = Town.t("noCurrentStatuses")))
                return@http
            }
            for (index in 0 until count) {
                val value = statuses[index]
                val row = el("div", "current-status-setting")
                row.appendChild(el("span", "current-status-setting-copy", text = value.text as? String ?: ""))
                row.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
                    button.setAttribute("type", "button")
                    button.onClick {
                        confirmCurrentStatusDelete(host, value.text as? String ?: "") {
                            http("DELETE", "/api/statuses/${encodeQuery(value.id as String)}") { deleteStatus, deleteBody ->
                                if (deleteStatus in 200..299) load() else toast(host, errorText(deleteBody, deleteStatus))
                            }
                        }
                    }
                })
                list.appendChild(row)
            }
        }
    }

    load()
    return section
}

private fun addCurrentStatusPill(host: HTMLElement): HTMLElement = el("button", "pill-btn current-status-add") { button ->
    button.setAttribute("type", "button")
    button.appendChild(el("span", text = Town.t("currentStatusAdd")))
    button.onClick {
        if (Town.me == null) showAuthDialog(host, onSuccess = { openCurrentStatusDialog(host) })
        else openCurrentStatusDialog(host)
    }
}

private fun currentStatusPill(host: HTMLElement, router: HistoryRouter, status: CurrentStatusDto): HTMLElement =
    el("button", "current-status-pill") { button ->
        val label = CurrentStatusStore.chipLabel(status, Town.language)
        val copyText = balancedTwoLineText(label)
        button.setAttribute("type", "button")
        button.setAttribute("aria-label", label)
        val avatar = el("span", "current-status-avatar")
        val photoUrl = status.photoUrl
        if (!photoUrl.isNullOrBlank()) {
            val image = el("img")
            image.setAttribute("src", photoUrl)
            image.setAttribute("alt", "")
            avatar.appendChild(image)
        } else {
            avatar.textContent = status.userName.take(1).uppercase()
        }
        button.appendChild(avatar)
        val copy = el("span", "current-status-copy")
        val nameStart = copyText.indexOf(status.userName).takeIf { status.userName.isNotBlank() && it >= 0 }
        if (nameStart == null) {
            copy.textContent = copyText
        } else {
            if (nameStart > 0) copy.appendChild(el("span", text = copyText.substring(0, nameStart)))
            copy.appendChild(el("strong", text = status.userName))
            val nameEnd = nameStart + status.userName.length
            if (nameEnd < copyText.length) copy.appendChild(el("span", text = copyText.substring(nameEnd)))
        }
        button.appendChild(copy)
        button.onClick {
            if (status.userId == Town.me?.id) confirmCurrentStatusDelete(host, status.text) {
                launchAction(JsSharedHolder.scope) {
                    if (JsSharedHolder.client.currentStatuses.delete(status.id)) toast(host, Town.t("statusDeleted"))
                }
            } else {
                openCurrentStatusMessage(host, router, status)
            }
        }
    }

private fun openCurrentStatusDialog(host: HTMLElement) {
    if (host.asDynamic().querySelector(".current-status-dialog") != null) return
    val backdrop = el("div", "dialog-backdrop current-status-dialog")
    val card = el("div", "dialog")
    card.setAttribute("role", "dialog")
    card.setAttribute("aria-modal", "true")
    card.appendChild(el("h2", text = Town.t("currentStatusTitle")))
    val input = el("input")
    input.setAttribute("type", "text")
    input.setAttribute("maxlength", Limits.STATUS_TEXT_MAX.toString())
    input.setAttribute("placeholder", Town.t("currentStatusPlaceholder"))
    input.setAttribute("aria-label", Town.t("currentStatusPlaceholder"))
    card.appendChild(input)
    card.appendChild(el("label", "current-status-duration-label", text = Town.t("currentStatusDuration")))
    val duration = el("select")
    listOf(
        CurrentStatusDuration.LONG_TERM to "currentStatusLongTerm",
        CurrentStatusDuration.TODAY to "currentStatusToday",
        CurrentStatusDuration.WEEK to "currentStatusWeek",
        CurrentStatusDuration.MONTH to "currentStatusMonth",
        CurrentStatusDuration.YEAR to "currentStatusYear",
    ).forEach { (key, label) ->
        val option = el("option", text = Town.t(label))
        option.setAttribute("value", key)
        duration.appendChild(option)
    }
    duration.asDynamic().value = CurrentStatusDuration.LONG_TERM
    card.appendChild(duration)
    val error = el("p", "form-error")
    error.asDynamic().hidden = true
    card.appendChild(error)
    val actions = el("div", "dialog-actions")
    actions.appendChild(el("button", "text-button", text = Town.t("cancel")) { button ->
        button.setAttribute("type", "button")
        button.onClick { backdrop.asDynamic().remove() }
    })
    actions.appendChild(el("button", "primary", text = Town.t("save")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            val text = (input.asDynamic().value as? String).orEmpty().trim()
            if (text.isBlank()) {
                error.textContent = Town.t("invalidStatus")
                error.asDynamic().hidden = false
                return@onClick
            }
            button.setAttribute("disabled", "disabled")
            launchAction(JsSharedHolder.scope) {
                val created = JsSharedHolder.client.currentStatuses.create(text, duration.asDynamic().value as? String)
                if (created != null) backdrop.asDynamic().remove() else {
                    button.removeAttribute("disabled")
                    error.textContent = JsSharedHolder.client.currentStatuses.state.value.error ?: Town.t("invalidStatus")
                    error.asDynamic().hidden = false
                }
            }
        }
    })
    card.appendChild(actions)
    backdrop.appendChild(card)
    backdrop.closeOnOutsideClick { backdrop.asDynamic().remove() }
    host.appendChild(backdrop)
    window.asDynamic().setTimeout({ input.asDynamic().focus() }, 30)
}

private fun openCurrentStatusMessage(host: HTMLElement, router: HistoryRouter, status: CurrentStatusDto) {
    if (Town.me == null) {
        showAuthDialog(host, onSuccess = { openCurrentStatusMessage(host, router, status) })
        return
    }
    http("GET", "/api/chats/direct/${encodeQuery(status.userId)}") { code, body ->
        if (code == 200) {
            val chatId = parseJson(body).id as? String ?: return@http
            launchAction(JsSharedHolder.scope) {
                val chat = JsSharedHolder.client.currentStatuses.message(status.id, "")
                if (chat != null) router.navigate("/messages/${chat.id}") else toast(host, Town.t("unavailable"))
            }
        } else if (code == 404) {
            openStatusFirstMessageDialog(host, router, status)
        } else {
            toast(host, errorText(body, code))
        }
    }
}

private fun openStatusFirstMessageDialog(host: HTMLElement, router: HistoryRouter, status: CurrentStatusDto) {
    if (host.asDynamic().querySelector(".current-status-message-dialog") != null) return
    val backdrop = el("div", "dialog-backdrop current-status-message-dialog")
    val card = el("div", "dialog")
    card.setAttribute("role", "dialog")
    card.setAttribute("aria-modal", "true")
    card.appendChild(el("h2", text = Town.t("messageUser", mapOf("name" to status.userName))))
    card.appendChild(el("p", "hint", text = status.text))
    val input = el("textarea")
    input.setAttribute("placeholder", Town.t("currentStatusMessage"))
    input.setAttribute("maxlength", Limits.CHAT_MESSAGE_MAX.toString())
    card.appendChild(input)
    val error = el("p", "form-error")
    error.asDynamic().hidden = true
    card.appendChild(error)
    val actions = el("div", "dialog-actions")
    actions.appendChild(el("button", "text-button", text = Town.t("cancel")) { button ->
        button.setAttribute("type", "button")
        button.onClick { backdrop.asDynamic().remove() }
    })
    actions.appendChild(el("button", "primary", text = Town.t("send")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            val text = (input.asDynamic().value as? String).orEmpty().trim()
            if (text.isBlank()) return@onClick
            button.setAttribute("disabled", "disabled")
            launchAction(JsSharedHolder.scope) {
                val chat = JsSharedHolder.client.currentStatuses.message(status.id, text)
                if (chat != null) {
                    backdrop.asDynamic().remove()
                    router.navigate("/messages/${chat.id}")
                } else {
                    button.removeAttribute("disabled")
                    error.textContent = JsSharedHolder.client.currentStatuses.state.value.error ?: Town.t("unavailable")
                    error.asDynamic().hidden = false
                }
            }
        }
    })
    card.appendChild(actions)
    backdrop.appendChild(card)
    backdrop.closeOnOutsideClick { backdrop.asDynamic().remove() }
    host.appendChild(backdrop)
    window.asDynamic().setTimeout({ input.asDynamic().focus() }, 30)
}

private fun confirmCurrentStatusDelete(host: HTMLElement, text: String, onConfirm: () -> Unit) {
    if (host.asDynamic().querySelector(".current-status-delete-dialog") != null) return
    val backdrop = el("div", "dialog-backdrop current-status-delete-dialog")
    val card = el("div", "dialog")
    card.appendChild(el("h2", text = Town.t("currentStatusDeleteAsk")))
    card.appendChild(el("p", "hint", text = text))
    val actions = el("div", "dialog-actions")
    actions.appendChild(el("button", "text-button", text = Town.t("cancel")) { button ->
        button.setAttribute("type", "button")
        button.onClick { backdrop.asDynamic().remove() }
    })
    actions.appendChild(el("button", "primary danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            backdrop.asDynamic().remove()
            onConfirm()
        }
    })
    card.appendChild(actions)
    backdrop.appendChild(card)
    backdrop.closeOnOutsideClick { backdrop.asDynamic().remove() }
    host.appendChild(backdrop)
}
