package quest.saigon.web

import quest.saigon.Language
import quest.saigon.NotificationCopy
import quest.saigon.shared.js.JsSharedHolder
import quest.saigon.shared.js.launchAction
import quest.saigon.shared.js.observeState
import web.html.HTMLElement
import web.window.window

internal object NotifyInbox {
    var unread = 0
        private set
    private var stopObserve: (() -> Unit)? = null
    private var lastSoundId: String? = null

    fun connect() {
        if (Town.me == null) {
            disconnect()
            return
        }
        val notifications = JsSharedHolder.client.notifications
        if (stopObserve == null) {
            stopObserve = observeState(JsSharedHolder.scope, notifications.state) { state ->
                unread = state.unreadCount.toInt()
                paintBadges()
                val latest = state.latestNotification
                if (latest != null && latest.id != lastSoundId) {
                    lastSoundId = latest.id
                    playNotifySound()
                }
                if (latest != null && latest.type.startsWith("proposal_")) PlansBadge.refresh()
            }
        }
        notifications.connect()
        WebPush.enable()
        ChatInbox.connect()
    }

    fun disconnect() {
        stopObserve?.invoke()
        stopObserve = null
        lastSoundId = null
        JsSharedHolder.client.notifications.disconnect()
        unread = 0
        paintBadges()
        ChatInbox.disconnect()
        WebPush.disable()
    }

    fun refresh() {
        if (Town.me == null) return
        launchAction(JsSharedHolder.scope) {
            JsSharedHolder.client.notifications.refreshUnread()
        }
    }

    fun markRead(id: String, then: () -> Unit = {}) {
        launchAction(JsSharedHolder.scope) {
            JsSharedHolder.client.notifications.markRead(id)
            then()
        }
    }

    fun markAllRead(then: () -> Unit = {}) {
        launchAction(JsSharedHolder.scope) {
            JsSharedHolder.client.notifications.markAllRead()
            then()
        }
    }

    fun paintBadges() {
        val nodes = web.dom.document.asDynamic().querySelectorAll(".notify-badge:not(.messages-badge)")
        val length = nodes.length as Int
        for (i in 0 until length) {
            val badge = nodes[i]
            badge.textContent = if (unread > 0) unread.toString() else ""
            badge.hidden = unread <= 0
        }
        val buttons = web.dom.document.asDynamic().querySelectorAll(".notify-btn:not(.messages-btn)")
        val count = buttons.length as Int
        for (i in 0 until count) {
            val button = buttons[i]
            if (unread > 0) button.classList.add("has-unread") else button.classList.remove("has-unread")
        }
    }
}

internal fun notificationButton(router: HistoryRouter, host: HTMLElement): HTMLElement {
    val button = el("button", "notify-btn")
    button.setAttribute("type", "button")
    button.setAttribute("aria-label", Town.t("openNotifications"))
    button.asDynamic().innerHTML = """
        <svg viewBox="0 0 24 24" aria-hidden="true">
            <path fill="currentColor" d="M12 22a2.2 2.2 0 0 0 2.2-2.2H9.8A2.2 2.2 0 0 0 12 22zm7-6.2V11a7 7 0 0 0-5-6.7V3.8a2 2 0 1 0-4 0v.5A7 7 0 0 0 5 11v4.8L3 18v1h18v-1l-2-2.2z"/>
        </svg>
    """.trimIndent()
    val badge = el("span", "notify-badge")
    badge.asDynamic().hidden = NotifyInbox.unread <= 0
    badge.textContent = if (NotifyInbox.unread > 0) NotifyInbox.unread.toString() else ""
    button.appendChild(badge)
    button.onClick { openNotifications(router, host) }
    return button
}

internal fun openNotifications(router: HistoryRouter, host: HTMLElement) {
    if (host.asDynamic().querySelector(".notify-sheet:not(.closing)") != null) return
    val backdrop = el("div", "dialog-backdrop notify-sheet")
    val card = el("div", "dialog notify-dialog")
    val head = el("div", "notify-head")
    head.appendChild(el("h2", text = Town.t("notifications")))
    val markAll = el("button", "text-button mark-all-read", text = Town.t("markAllRead"))
    markAll.setAttribute("type", "button")
    markAll.setAttribute("hidden", "hidden")
    head.appendChild(markAll)
    val closeBtn = el("button", "icon-btn dialog-close", text = "×")
    closeBtn.setAttribute("type", "button")
    closeBtn.setAttribute("aria-label", Town.t("close"))
    closeBtn.onClick { backdrop.asDynamic().remove() }
    head.appendChild(closeBtn)
    card.appendChild(head)
    val list = el("div", "notify-list")
    card.appendChild(list)
    card.appendChild(el("button", "text-button", text = Town.t("close")) { button ->
        button.setAttribute("type", "button")
        button.onClick { backdrop.asDynamic().remove() }
    })
    backdrop.appendChild(card)
    backdrop.closeOnOutsideClick { backdrop.asDynamic().remove() }
    host.appendChild(backdrop)
    http("GET", "/api/notifications") { status, body ->
        if (status != 200) {
            list.appendChild(el("p", "hint", text = errorText(body, status)))
            return@http
        }
        val parsed = parseJson(body)
        NotifyInbox.refresh()
        val notes = parsed.notifications
        val length = notes.length as Int
        var hasUnread = false
        for (i in 0 until length) {
            if (notes[i].read != true) hasUnread = true
        }
        if (hasUnread) {
            markAll.removeAttribute("hidden")
            markAll.onClick {
                NotifyInbox.markAllRead {
                    backdrop.asDynamic().remove()
                    openNotifications(router, host)
                }
            }
        }
        if (length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("noNotifications")))
            return@http
        }
        for (i in 0 until length) {
            val note = notes[i]
            val read = note.read == true
            val item = el("div", if (read) "notify-item" else "notify-item unread")
            item.setAttribute("role", "group")
            item.setAttribute("tabindex", "0")
            val actor = (note.actorName as? String).orEmpty()
            val preview = (note.preview as? String).orEmpty()
            val type = (note.type as? String).orEmpty()
            val contextName = (note.contextName as? String).orEmpty()
            val title = NotificationCopy.title(Town.language, type, actor, preview, contextName)
            val headRow = el("div", "notify-head-row")
            headRow.appendChild(el("strong", text = title))
            headRow.appendChild(el("em", text = relativeTime(num(note.createdAt).toLong())))
            item.appendChild(headRow)
            val proposalStatus = (note.proposalStatus as? String).orEmpty()
            if (type.startsWith("proposal_")) {
                val topicName = (note.topicName as? String).orEmpty().ifBlank { Town.t("other") }
                val contextLine = listOf(contextName, topicName).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                if (contextLine.isNotBlank()) item.appendChild(el("span", "notify-thing", text = contextLine))
                val peopleArr = note.people
                val peopleCount = num(peopleArr.length).toInt()
                if (peopleCount > 0) {
                    val faces = el("div", "notify-faces")
                    for (p in 0 until peopleCount) {
                        val person = peopleArr[p]
                        val userId = (person.userId as? String).orEmpty()
                        val name = (person.name as? String).orEmpty()
                        val photo = (person.photoUrl as? String)?.takeIf { it.isNotBlank() }?.let(::prefixServerOrigin)
                        val button = el("button", "face-btn") {
                            it.setAttribute("type", "button")
                            it.setAttribute("aria-label", name)
                        }
                        button.appendChild(personFace(photo, name))
                        button.asDynamic().addEventListener("click", { event: dynamic ->
                            event.stopPropagation()
                            if (userId.isNotBlank()) router.navigate("/u/${encodeQuery(userId)}")
                        })
                        faces.appendChild(button)
                    }
                    val countKey = if (peopleCount == 1) "wantMembersCount.one" else "wantMembersCount"
                    faces.appendChild(el("span", "face-count", text = Town.t(countKey, mapOf("count" to peopleCount.toString()))))
                    item.appendChild(faces)
                } else {
                    val namesArr = note.peopleNames
                    val namesCount = num(namesArr.length).toInt()
                    if (namesCount > 0) {
                        val names = mutableListOf<String>()
                        for (n in 0 until namesCount) {
                            val nm = namesArr[n] as? String
                            if (!nm.isNullOrBlank()) names.add(nm)
                        }
                        val line = if (names.size <= 2) {
                            names.joinToString(", ")
                        } else {
                            Town.t("peopleNamesAndMore", mapOf("first" to names[0], "second" to names[1], "count" to (names.size - 2).toString()))
                        }
                        if (line.isNotBlank()) item.appendChild(el("span", "notify-people", text = line))
                    }
                }
            }
            if (preview.isNotBlank()) item.appendChild(el("span", "notify-body", text = NotificationCopy.body(preview)))
            val id = note.id as String
            val postId = note.postId as String
            val chatId = (note.chatId as? String).orEmpty()
            val actorId = (note.actorId as? String).orEmpty()
            val effectiveType = NotificationCopy.effectiveType(type, proposalStatus)
            val thingId = (note.thingId as? String).orEmpty()
            fun primaryAction() {
                if (type == "proposal_received" && proposalStatus == "pending") {
                    NotifyInbox.markRead(id) { item.asDynamic().classList.remove("unread") }
                    return
                }
                NotifyInbox.markRead(id) {
                    backdrop.asDynamic().remove()
                    if (type == "room_message" && actorId.isNotBlank()) {
                        openDirectChat(host, router, actorId, actor)
                    } else if (type == "doing_now") {
                        openDoingNowGroupChat(host, router, postId)
                    } else if ((effectiveType == "proposal_declined" || effectiveType == "proposal_cancelled" || type == "thing_interest_joined") && thingId.isNotBlank()) {
                        http("GET", "/api/things/${encodeQuery(thingId)}") { thingStatus, thingBody ->
                            if (thingStatus == 200) {
                                openInterestedUsersSheet(host, router, parseJson(thingBody)) {}
                            } else {
                                toast(host, Town.t("thingUnavailable"))
                            }
                        }
                    } else {
                        router.navigate(NotificationCopy.path(effectiveType, postId, chatId, actorId))
                    }
                }
            }
            item.asDynamic().addEventListener("click", { event: dynamic ->
                if (event.target != null && event.target.closest != undefined && event.target.closest("button") != null) return@addEventListener
                primaryAction()
            })
            item.asDynamic().addEventListener("keydown", { event: dynamic ->
                if (event.key == "Enter" || event.key == " ") {
                    event.preventDefault()
                    primaryAction()
                }
            })
            val actions = el("div", "notify-actions")
            if (type == "proposal_received" && proposalStatus == "pending") {
                val accept = el("button", "primary notify-action", text = Town.t("accept"))
                accept.setAttribute("type", "button")
                accept.asDynamic().addEventListener("click", { event: dynamic ->
                    event.stopPropagation()
                    proposalNotificationAction(host, router, backdrop, id, postId, accept = true)
                })
                actions.appendChild(accept)
                val decline = el("button", "secondary notify-action", text = Town.t("decline"))
                decline.setAttribute("type", "button")
                decline.asDynamic().addEventListener("click", { event: dynamic ->
                    event.stopPropagation()
                    proposalNotificationAction(host, router, backdrop, id, postId, accept = false)
                })
                actions.appendChild(decline)
            } else {
                val primary = el("button", "primary notify-action", text = NotificationCopy.actionLabel(Town.language, effectiveType, actor))
                primary.setAttribute("type", "button")
                primary.asDynamic().addEventListener("click", { event: dynamic ->
                    event.stopPropagation()
                    primaryAction()
                })
                actions.appendChild(primary)
                NotificationCopy.secondaryActionLabel(Town.language, effectiveType, actor)?.let { label ->
                    val secondary = el("button", "secondary notify-action", text = label)
                    secondary.setAttribute("type", "button")
                    secondary.asDynamic().addEventListener("click", { event: dynamic ->
                        event.stopPropagation()
                        NotifyInbox.markRead(id) {
                            backdrop.asDynamic().remove()
                            if (type == "doing_now" && actorId.isNotBlank()) {
                                openDirectChat(host, router, actorId, actor)
                            } else {
                                NotificationCopy.secondaryPath(type, postId)?.let(router::navigate)
                            }
                        }
                    })
                    actions.appendChild(secondary)
                }
            }
            item.appendChild(actions)
            list.appendChild(item)
        }
    }
}

private fun openDoingNowGroupChat(host: HTMLElement, router: HistoryRouter, shareId: String) {
    http("POST", "/api/doing-now-shares/${encodeQuery(shareId)}/chat") { status, body ->
        if (status !in 200..299) {
            toast(host, errorText(body, status))
            return@http
        }
        val chatId = parseJson(body).id as? String ?: return@http
        router.navigate("/messages/${encodeQuery(chatId)}")
    }
}

private fun proposalNotificationAction(
    host: HTMLElement,
    router: HistoryRouter,
    backdrop: HTMLElement,
    notificationId: String,
    proposalId: String,
    accept: Boolean,
) {
    val path = if (accept) "/api/proposals/$proposalId/accept" else "/api/proposals/$proposalId/decline"
    http("POST", path) { status, text ->
        if (status == 200) {
            NotifyInbox.markRead(notificationId)
            PlansBadge.refresh()
            backdrop.asDynamic().remove()
            if (accept) {
                soundSuccess()
                val chatId = (parseJson(text).chatId as? String).orEmpty()
                if (chatId.isNotBlank()) router.navigate("/messages/${encodeQuery(chatId)}") else router.navigate("/")
            } else {
                openNotifications(router, host)
            }
        } else {
            val code = (parseJson(text).error as? String).orEmpty()
            if (code == "proposal_expired" || code == "proposal_cancelled" || code == "proposal_not_pending") {
                toast(host, Town.t("proposalExpired"))
                backdrop.asDynamic().remove()
                openNotifications(router, host)
            } else {
                toast(host, errorText(text, status))
            }
        }
    }
}

internal fun playNotifySound() {
    try {
        val ctx = js("new (window.AudioContext || window.webkitAudioContext)()")
        val osc = ctx.createOscillator()
        val gain = ctx.createGain()
        osc.type = "sine"
        osc.frequency.value = 880
        gain.gain.setValueAtTime(0.0001, ctx.currentTime)
        gain.gain.exponentialRampToValueAtTime(0.08, ctx.currentTime + 0.02)
        gain.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + 0.16)
        osc.connect(gain)
        gain.connect(ctx.destination)
        osc.start()
        osc.stop(ctx.currentTime + 0.18)
    } catch (_: Throwable) {
    }
}

internal fun openNotificationStream(
    path: String = "/api/notifications/stream",
    onEvent: (dynamic) -> Unit,
    onReconnect: () -> Unit = {},
): () -> Unit {
    var stopped = false
    var connected = false
    var abort = js("new AbortController()")
    var retryTimer: dynamic = null
    var start: () -> Unit = {}
    fun clearRetry() {
        if (retryTimer != null && retryTimer != undefined) {
            window.asDynamic().clearTimeout(retryTimer)
        }
        retryTimer = null
    }
    fun retry() {
        if (stopped) return
        clearRetry()
        retryTimer = window.asDynamic().setTimeout({
            retryTimer = null
            start()
        }, 1200)
    }
    start = start@{
        if (stopped) return@start
        abort = js("new AbortController()")
        val init = js("({})")
        init.method = "GET"
        init.credentials = "include"
        init.signal = abort.signal
        init.cache = "no-store"
        val headers = js("({})")
        headers["Accept"] = "text/event-stream"
        headers["Cache-Control"] = "no-cache"
        init.headers = headers
        window.asDynamic().fetch(prefixServerOrigin(path), init).then({ response: dynamic ->
            if (stopped) return@then
            if (response.ok != true) {
                retry()
                return@then
            }
            val reader = response.body?.getReader()
            if (reader == null || reader == undefined) {
                retry()
                return@then
            }
            if (connected) onReconnect()
            connected = true
            val decoder = js("new TextDecoder()")
            var buffer = ""
            fun pump() {
                if (stopped) return
                reader.read().then({ chunk: dynamic ->
                    if (stopped) return@then
                    if (chunk.done == true) {
                        retry()
                        return@then
                    }
                    buffer += decoder.decode(chunk.value) as String
                    val parts = buffer.replace("\r\n", "\n").split("\n\n")
                    buffer = parts.last()
                    for (i in 0 until parts.size - 1) {
                        val block = parts[i]
                        val line = block.lines().firstOrNull { it.startsWith("data:") } ?: continue
                        val json = line.removePrefix("data:").trim()
                        if (json.isBlank() || json == "{}") continue
                        try {
                            onEvent(parseJson(json))
                        } catch (_: Throwable) {
                        }
                    }
                    pump()
                }, { _: dynamic -> retry() })
            }
            pump()
        }, { _: dynamic -> retry() })
    }
    start()
    return {
        stopped = true
        clearRetry()
        try {
            abort.abort()
        } catch (_: Throwable) {
        }
    }
}

internal object WebPush {
    fun enable() {
        if (Town.me == null) return
        try {
            val notification = window.asDynamic().Notification
            val serviceWorker = web.navigator.navigator.asDynamic().serviceWorker
            if (notification == null || notification == undefined) return
            if (serviceWorker == null || serviceWorker == undefined) return
            http("GET", "/api/push/vapid") { status, body ->
                if (status != 200) return@http
                val publicKey = (parseJson(body).publicKey as? String)?.takeIf { it.isNotBlank() } ?: return@http
                requestPermissionThenSubscribe(publicKey)
            }
        } catch (_: Throwable) {
        }
    }

    fun disable() {
        try {
            val serviceWorker = web.navigator.navigator.asDynamic().serviceWorker
            if (serviceWorker == null || serviceWorker == undefined) return
            serviceWorker.ready.then({ registration: dynamic ->
                registration.pushManager.getSubscription().then({ subscription: dynamic ->
                    if (subscription == null || subscription == undefined) return@then
                    val endpoint = (subscription.endpoint as? String).orEmpty()
                    try {
                        subscription.unsubscribe()
                    } catch (_: Throwable) {
                    }
                    if (endpoint.isNotBlank()) {
                        val payload = js("({})")
                        payload.endpoint = endpoint
                        http("DELETE", "/api/push/subscribe", jsonStringify(payload)) { _, _ -> }
                    }
                })
            })
        } catch (_: Throwable) {
        }
    }

    private fun requestPermissionThenSubscribe(publicKey: String) {
        val permission = window.asDynamic().Notification.permission as? String
        if (permission == "denied") return
        if (permission == "granted") {
            subscribe(publicKey)
            return
        }
        window.asDynamic().Notification.requestPermission().then({ result: dynamic ->
            if (result == "granted") subscribe(publicKey)
        })
    }

    private fun subscribe(publicKey: String) {
        web.navigator.navigator.asDynamic().serviceWorker.ready.then({ registration: dynamic ->
            val options = js("({})")
            options.userVisibleOnly = true
            options.applicationServerKey = vapidKeyBytes(publicKey)
            registration.pushManager.subscribe(options).then({ subscription: dynamic ->
                val json = subscription.toJSON()
                val payload = js("({})")
                payload.endpoint = json.endpoint
                payload.keys = json.keys
                payload.language = if (Town.language == Language.VI) "vi" else "en"
                http("POST", "/api/push/subscribe", jsonStringify(payload)) { _, _ -> }
            })
        })
    }

    private fun vapidKeyBytes(key: String): dynamic {
        var value = key.replace("-", "+").replace("_", "/")
        while (value.length % 4 != 0) value += "="
        val raw = window.asDynamic().atob(value) as String
        val bytes = js("new Uint8Array(raw.length)")
        for (i in 0 until raw.length) {
            bytes[i] = raw.asDynamic().charCodeAt(i)
        }
        return bytes
    }
}
