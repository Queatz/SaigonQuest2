package quest.saigon.web

import kotlin.math.ceil
import web.dom.document
import web.html.HTMLElement

private var peekDismissedFor: String? = null

internal fun resetPeekDismissal() {
    peekDismissedFor = null
}

internal object PlansBadge {
    var pending = 0
        private set

    fun setPending(count: Int) {
        pending = count
        paint()
    }

    fun refresh() {
        if (Town.me == null) {
            setPending(0)
            return
        }
        http("GET", "/api/me/proposals?limit=1") { status, text ->
            if (status == 200) setPending(num(parseJson(text).proposals.length).toInt())
        }
    }

    private fun paint() {
        val dots = document.asDynamic().querySelectorAll(".plans-dot")
        val length = dots.length as Int
        for (i in 0 until length) {
            dots[i].hidden = pending <= 0
        }
    }
}

internal fun attachPeekPanel(host: HTMLElement, router: HistoryRouter) {
    val me = Town.me ?: return
    if (peekDismissedFor == me.id) return
    if (document.body.asDynamic().querySelector(".peek-sheet") != null) return
    PeekPanel(host, router).load(initial = true)
}

internal fun openPlansPeek(host: HTMLElement, router: HistoryRouter) {
    if (Town.me == null) return
    if (document.body.asDynamic().querySelector(".peek-sheet") != null) return
    PeekPanel(host, router).load(initial = true, forceOpen = true)
}

private class PeekPanel(
    private val host: HTMLElement,
    private val router: HistoryRouter,
) {
    private var incoming: List<dynamic> = emptyList()
    private var plans: List<dynamic> = emptyList()
    private var outgoing: List<dynamic> = emptyList()
    private var chrome: SheetChrome? = null
    private var body: HTMLElement? = null
    private var busy = false

    fun load(initial: Boolean, forceOpen: Boolean = false) {
        http("GET", "/api/me/proposals?limit=20") { status, text ->
            incoming = if (status == 200) toList(parseJson(text).proposals) else emptyList()
            PlansBadge.setPending(incoming.size)
            http("GET", "/api/me/proposals?box=plans&limit=20") { planStatus, planText ->
                plans = if (planStatus == 200) {
                    toList(parseJson(planText).proposals).filter {
                        (it.chatId as? String)?.isNotBlank() == true && it.cancelled != true
                    }
                } else {
                    emptyList()
                }
                http("GET", "/api/me/proposals?box=outgoing&limit=20") { outStatus, outText ->
                    outgoing = if (outStatus == 200) {
                        toList(parseJson(outText).proposals).filter {
                            it.cancelled != true && (it.chatId as? String)?.isNotBlank() != true
                        }
                    } else {
                        emptyList()
                    }
                    if (!host.asDynamic().isConnected) return@http
                    if (initial) {
                        if (incoming.isEmpty() && plans.isEmpty() && outgoing.isEmpty() && !forceOpen) return@http
                        open()
                    } else if (incoming.isEmpty() && plans.isEmpty() && outgoing.isEmpty()) {
                        chrome?.close()
                        chrome = null
                    } else {
                        paint()
                    }
                }
            }
        }
    }

    private fun open() {
        val chrome = SheetChrome("comment-sheet peek-sheet", Town.t("activePlans"), beforeClose = {
            peekDismissedFor = Town.me?.id
        })
        this.chrome = chrome
        val body = el("div", "peek-body")
        this.body = body
        chrome.sheet.appendChild(body)
        paint()
        chrome.open(document.body)
    }

    private fun paint() {
        val body = this.body ?: return
        body.clear()
        if (incoming.isNotEmpty()) {
            body.appendChild(el("div", "peek-section-title", text = Town.t("incomingProposals")))
            incoming.forEach { body.appendChild(incomingCard(it)) }
        }
        if (plans.isNotEmpty()) {
            body.appendChild(el("div", "peek-section-title", text = Town.t("activePlans")))
            plans.forEach { body.appendChild(planRow(it)) }
        }
        if (outgoing.isNotEmpty()) {
            body.appendChild(el("div", "peek-section-title", text = Town.t("yourPendingProposals")))
            outgoing.forEach { body.appendChild(outgoingCard(it)) }
        }
        if (incoming.isEmpty() && plans.isEmpty() && outgoing.isEmpty()) {
            body.appendChild(el("p", "hint", text = Town.t("noNotifications")))
        }
    }

    private fun incomingCard(proposal: dynamic): HTMLElement {
        val card = el("div", "home-card peek-card")
        val head = el("div", "peek-head")
        head.appendChild(personFace((proposal.senderPhotoUrl as? String)?.let(::prefixServerOrigin), (proposal.senderName as? String).orEmpty()))
        val info = el("div", "peek-head-info")
        info.appendChild(el("div", "peek-title", text = Town.t("notificationProposalReceived", mapOf("name" to (proposal.senderName as? String).orEmpty()))))
        val daysLeft = ceil((num(proposal.expiresAt) - num(js("Date.now()"))) / 86_400_000.0).toInt().coerceAtLeast(1)
        val expiryKey = if (daysLeft == 1) "expiresInDays.one" else "expiresInDays"
        info.appendChild(el("div", "peek-expiry", text = Town.t(expiryKey, mapOf("count" to daysLeft.toString()))))
        head.appendChild(info)
        card.appendChild(head)
        val thingText = localizedTranslation(proposal.translations, "text", (proposal.thingText as? String).orEmpty())
        if (thingText.isNotBlank()) card.appendChild(el("div", "peek-thing", text = thingText))
        val topicName = localizedTranslation(proposal.translations, "topicName", (proposal.topicName as? String).orEmpty()).ifBlank { Town.t("other") }
        card.appendChild(el("div", "peek-topic", text = topicName))
        val note = (proposal.note as? String).orEmpty()
        if (note.isNotBlank()) card.appendChild(el("div", "peek-note", text = note))
        if (num(proposal.people.length).toInt() > 0) {
            card.appendChild(faceStack(proposal.people) { person ->
                openMiniProfile(
                    document.body,
                    (person.name as? String).orEmpty(),
                    (person.photoUrl as? String)?.let(::prefixServerOrigin),
                    (person.location as? String).orEmpty(),
                    "",
                    (person.id as? String).orEmpty(),
                    router,
                )
            })
        } else {
            val peopleLine = nameList(proposal.peopleNames)
            if (peopleLine.isNotBlank()) card.appendChild(el("div", "peek-people", text = peopleLine))
        }
        val actions = el("div", "peek-actions")
        val accept = el("button", "home-pill primary", text = Town.t("accept"))
        accept.setAttribute("type", "button")
        if (busy) accept.asDynamic().disabled = true
        accept.onClick { respond(proposal.id as String, accept = true) }
        actions.appendChild(accept)
        val decline = el("button", "home-pill secondary", text = Town.t("decline"))
        decline.setAttribute("type", "button")
        if (busy) decline.asDynamic().disabled = true
        decline.onClick { respond(proposal.id as String, accept = false) }
        actions.appendChild(decline)
        card.appendChild(actions)
        return card
    }

    private fun planRow(plan: dynamic): HTMLElement {
        val row = el("div", "peek-plan")
        row.appendChild(personFace((plan.senderPhotoUrl as? String)?.let(::prefixServerOrigin), (plan.senderName as? String).orEmpty()))
        val info = el("div", "peek-plan-info")
        val titleLine = el("div", "peek-plan-title-line")
        val title = localizedTranslation(plan.translations, "text", (plan.thingText as? String).orEmpty()).takeIf { it.isNotBlank() } ?: (plan.senderName as? String).orEmpty()
        titleLine.appendChild(el("div", "peek-plan-title", text = title))
        if (num(plan.unreadCount) > 0) titleLine.appendChild(el("span", "unread-dot") { it.setAttribute("aria-hidden", "true") })
        info.appendChild(titleLine)
        val lastMessage = (plan.lastMessageText as? String).orEmpty()
        if (lastMessage.isNotBlank()) {
            val sender = (plan.lastMessageSenderName as? String).orEmpty()
            val preview = if (sender.isNotBlank()) "$sender: $lastMessage" else lastMessage
            info.appendChild(el("div", "peek-plan-people", text = preview))
        } else {
            val peopleLine = peopleNames(plan.people)
            if (peopleLine.isNotBlank()) info.appendChild(el("div", "peek-plan-people", text = peopleLine))
        }
        row.appendChild(info)
        val dismiss = el("button", "icon-btn peek-dismiss", text = "×") { button ->
            button.setAttribute("type", "button")
            button.setAttribute("aria-label", Town.t("dismissPlan"))
        }
        dismiss.asDynamic().addEventListener("click", { event: dynamic ->
            event.stopPropagation()
            dismissPlan(plan.id as String)
        })
        row.appendChild(dismiss)
        row.onClick {
            soundTap()
            val chatId = (plan.chatId as? String).orEmpty()
            chrome = null
            if (chatId.isNotBlank()) router.navigate("/messages/${encodeQuery(chatId)}")
        }
        return row
    }

    private fun outgoingCard(proposal: dynamic): HTMLElement {
        val card = el("div", "home-card peek-card")
        val thingText = localizedTranslation(proposal.translations, "text", (proposal.thingText as? String).orEmpty())
        if (thingText.isNotBlank()) card.appendChild(el("div", "peek-thing", text = thingText))
        val note = (proposal.note as? String).orEmpty()
        if (note.isNotBlank()) card.appendChild(el("div", "peek-note", text = note))
        val peopleLine = peopleNames(proposal.people)
        if (peopleLine.isNotBlank()) card.appendChild(el("div", "peek-people", text = peopleLine))
        val cancel = el("button", "home-pill secondary", text = Town.t("cancelProposal"))
        cancel.setAttribute("type", "button")
        if (busy) cancel.asDynamic().disabled = true
        cancel.onClick { cancelOutgoing(proposal.id as String) }
        card.appendChild(cancel)
        return card
    }

    private fun dismissPlan(proposalId: String) {
        val me = Town.me ?: return
        if (proposalId in me.dismissedPlans) return
        val updated = me.dismissedPlans + proposalId
        plans = plans.filter { (it.id as? String) != proposalId }
        Town.me = me.copy(dismissedPlans = updated)
        paint()
        val payload = js("({})")
        payload.dismissedPlans = updated.toTypedArray()
        http("PATCH", "/api/me", json = jsonStringify(payload)) { status, text ->
            if (status != 200) {
                Town.me = Town.me?.copy(dismissedPlans = me.dismissedPlans)
                if (host.asDynamic().isConnected) {
                    toast(host, errorText(text, status))
                    load(initial = false)
                }
            }
        }
    }

    private fun cancelOutgoing(proposalId: String) {
        if (busy) return
        busy = true
        paint()
        http("POST", "/api/proposals/$proposalId/cancel") { status, text ->
            busy = false
            if (!host.asDynamic().isConnected) return@http
            if (status == 200) {
                outgoing = outgoing.filter { (it.id as? String) != proposalId }
                if (incoming.isEmpty() && plans.isEmpty() && outgoing.isEmpty()) {
                    chrome?.close()
                    chrome = null
                } else {
                    paint()
                }
            } else {
                toast(host, errorText(text, status))
                paint()
            }
        }
    }

    private fun faceStack(people: dynamic, onProfile: (dynamic) -> Unit): HTMLElement {
        val stack = el("div", "peek-faces")
        val length = num(people.length).toInt()
        for (i in 0 until length) {
            val person = people[i]
            val id = (person.id as? String).orEmpty()
            val name = (person.name as? String).orEmpty()
            val photo = (person.photoUrl as? String)?.takeIf { it.isNotBlank() }?.let(::prefixServerOrigin)
            val button = el("button", "face-btn") { it.setAttribute("type", "button"); it.setAttribute("aria-label", name) }
            button.appendChild(personFace(photo, name))
            button.asDynamic().addEventListener("click", { event: dynamic ->
                event.stopPropagation()
                if (id.isNotBlank()) onProfile(person)
            })
            stack.appendChild(button)
        }
        val countKey = if (length == 1) "wantMembersCount.one" else "wantMembersCount"
        stack.appendChild(el("span", "face-count", text = Town.t(countKey, mapOf("count" to length.toString()))))
        return stack
    }

    private fun nameList(arr: dynamic): String {
        val length = num(arr.length).toInt()
        val names = mutableListOf<String>()
        for (i in 0 until length) {
            val name = (arr[i] as? String).orEmpty()
            if (name.isNotBlank()) names.add(name)
        }
        return names.joinToString(", ")
    }

    private fun respond(id: String, accept: Boolean) {
        if (busy) return
        busy = true
        paint()
        val path = if (accept) "/api/proposals/$id/accept" else "/api/proposals/$id/decline"
        http("POST", path) { status, text ->
            busy = false
            if (!host.asDynamic().isConnected) return@http
            if (status == 200) {
                if (accept) {
                    soundSuccess()
                    val chatId = (parseJson(text).chatId as? String).orEmpty()
                    chrome = null
                    if (chatId.isNotBlank()) router.navigate("/messages/${encodeQuery(chatId)}")
                } else {
                    load(initial = false)
                }
            } else {
                val code = (parseJson(text).error as? String).orEmpty()
                if (code == "proposal_expired" || code == "proposal_cancelled" || code == "proposal_not_pending") {
                    toast(host, Town.t("proposalExpired"))
                    load(initial = false)
                } else {
                    toast(host, errorText(text, status))
                    paint()
                }
            }
        }
    }

    private fun peopleNames(arr: dynamic): String {
        val length = num(arr.length).toInt()
        val names = mutableListOf<String>()
        for (i in 0 until length) {
            val name = (arr[i].name as? String).orEmpty()
            if (name.isNotBlank()) names.add(name)
        }
        return names.joinToString(", ")
    }

    private fun toList(arr: dynamic): List<dynamic> {
        val out = mutableListOf<dynamic>()
        val length = num(arr.length).toInt()
        for (i in 0 until length) out.add(arr[i])
        return out
    }
}
