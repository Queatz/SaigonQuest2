package quest.saigon.web

import quest.saigon.Limits
import web.dom.document
import web.html.HTMLElement

internal fun openInterestedUsersSheet(
    host: HTMLElement,
    router: HistoryRouter,
    thing: dynamic,
    onChanged: () -> Unit,
) {
    if (document.body.asDynamic().querySelector(".interested-sheet") != null) return
    val thingId = thing.id as String
    val me = Town.me
    val maxOthers = Limits.PROPOSAL_PARTICIPANTS_MAX - 1
    val chrome = SheetChrome("comment-sheet interested-sheet", Town.t("interestedUsers"))
    val body = el("div", "interested-body")
    chrome.sheet.appendChild(body)

    var people: List<dynamic> = emptyList()
    var loading = true
    var leaving = false
    val selected = mutableSetOf<String>()
    var noteStep = false
    var note = ""
    var sending = false
    var errorMessage: String? = null
    var showPlansAction = false

    fun selectedPeople(): List<dynamic> = people.filter { (it.id as String) in selected }

    fun faceButton(photoUrl: String?, name: String, id: String, location: String = "", intro: String = ""): HTMLElement {
        val button = el("button", "face-btn") { it.setAttribute("type", "button"); it.setAttribute("aria-label", name) }
        button.appendChild(personFace(photoUrl, name))
        button.asDynamic().addEventListener("click", { event: dynamic ->
            event.stopPropagation()
            openMiniProfile(document.body, name, photoUrl, location, intro, id, router)
        })
        return button
    }

    fun planLabel(): String {
        return if (selected.isEmpty()) {
            Town.t("planWithEveryone", mapOf("count" to (minOf(maxOthers, people.size) + 1).toString()))
        } else {
            val sel = selectedPeople()
            val names = when (sel.size) {
                1 -> (sel[0].name as? String).orEmpty()
                2 -> Town.t("andJoin", mapOf("a" to (sel[0].name as? String).orEmpty(), "b" to (sel[1].name as? String).orEmpty()))
                else -> sel.joinToString(", ") { (it.name as? String).orEmpty() }
            }
            Town.t("planWithNames", mapOf("names" to names))
        }
    }

    fun paint() {
        body.clear()
        val thingText = localizedTranslation(thing.translations, "text", (thing.text as? String).orEmpty())
        if (thingText.isNotBlank()) body.appendChild(el("div", "interested-thing", text = thingText))
        val topicName = localizedTranslation(thing.translations, "topicName", (thing.topicName as? String).orEmpty()).ifBlank { Town.t("other") }
        body.appendChild(el("div", "interested-topic", text = topicName))
        if (noteStep) {
            body.appendChild(el("div", "interested-plan-label", text = planLabel()))
            val invitees = if (selected.isEmpty()) people.take(maxOthers) else selectedPeople()
            val faces = el("div", "peek-faces interested-faces")
            if (me != null) faces.appendChild(faceButton(me.photoUrl?.let(::prefixServerOrigin), me.name, me.id, me.location, me.intro))
            invitees.forEach { person ->
                faces.appendChild(faceButton(
                    (person.photoUrl as? String)?.let(::prefixServerOrigin),
                    (person.name as? String).orEmpty(),
                    person.id as String,
                    (person.location as? String).orEmpty(),
                    (person.intro as? String).orEmpty(),
                ))
            }
            body.appendChild(faces)
            val noteInput = el("textarea", "interested-note")
            noteInput.setAttribute("placeholder", Town.t("proposalNotePlaceholder"))
            noteInput.setAttribute("rows", "2")
            noteInput.setAttribute("maxlength", Limits.PROPOSAL_NOTE_MAX.toString())
            noteInput.asDynamic().value = note
            noteInput.asDynamic().addEventListener("input", { note = noteInput.asDynamic().value as String })
            body.appendChild(noteInput)
            noteInput.asDynamic().focus()
            errorMessage?.let { message ->
                body.appendChild(el("div", "interested-error", text = message))
                if (showPlansAction) {
                    val plansButton = el("button", "home-pill secondary interested-plans", text = Town.t("activePlans"))
                    plansButton.setAttribute("type", "button")
                    plansButton.onClick { openPlansPeek(host, router) }
                    body.appendChild(plansButton)
                }
            }
            val send = el("button", "home-pill primary interested-send", text = Town.t("sendProposal"))
            send.setAttribute("type", "button")
            if (sending) send.asDynamic().disabled = true
            send.onClick {
                if (sending) return@onClick
                sending = true
                errorMessage = null
                showPlansAction = false
                paint()
                val userIds = if (selected.isEmpty()) people.take(maxOthers).map { it.id as String } else selected.toList()
                val payload = js("({})")
                payload.note = note.trim()
                payload.userIds = userIds.toTypedArray()
                http("POST", "/api/things/$thingId/proposals", json = jsonStringify(payload)) { status, text ->
                    sending = false
                    if (!chrome.sheet.asDynamic().isConnected) return@http
                    if (status == 201 || status == 200) {
                        soundSend()
                        toast(host, Town.t("proposalSent"))
                        chrome.close()
                        onChanged()
                    } else {
                        val code = (parseJson(text).error as? String).orEmpty()
                        showPlansAction = code == "too_many_proposals"
                        errorMessage = if (showPlansAction) Town.t("tooManyProposals") else errorText(text, status)
                        paint()
                    }
                }
            }
            body.appendChild(send)
            val back = el("button", "text-button interested-back", text = Town.t("back"))
            back.setAttribute("type", "button")
            back.onClick { noteStep = false; errorMessage = null; showPlansAction = false; paint() }
            body.appendChild(back)
            return
        }

        val list = el("div", "interested-list")
        if (thing.interested == true && me != null) {
            val youRow = el("div", "interested-row")
            val face = personFace(me.photoUrl?.let(::prefixServerOrigin), me.name)
            face.asDynamic().classList.add("face-link")
            face.asDynamic().addEventListener("click", { event: dynamic ->
                event.stopPropagation()
                openMiniProfile(document.body, me.name, me.photoUrl?.let(::prefixServerOrigin), me.location, me.intro, me.id, router)
            })
            youRow.appendChild(face)
            val info = el("div", "interested-info")
            info.appendChild(el("div", "interested-name", text = Town.t("youLabel")))
            val youSecondary = listOf(me.location, me.intro).filter { it.isNotBlank() }.joinToString(" · ")
            if (youSecondary.isNotBlank()) info.appendChild(el("div", "interested-location", text = youSecondary))
            youRow.appendChild(info)
            val out = el("button", "home-pill secondary interested-out", text = Town.t("countMeOut"))
            out.setAttribute("type", "button")
            if (leaving) out.asDynamic().disabled = true
            out.onClick {
                if (leaving) return@onClick
                leaving = true
                paint()
                http("DELETE", "/api/things/$thingId/interest") { status, _ ->
                    leaving = false
                    if (!chrome.sheet.asDynamic().isConnected) return@http
                    if (status == 200) {
                        chrome.close()
                        onChanged()
                    } else {
                        paint()
                    }
                }
            }
            youRow.appendChild(out)
            list.appendChild(youRow)
        }
        if (loading) {
            list.appendChild(el("div", "interested-loading") { it.appendChild(el("span", "spinner")) })
        } else {
            people.forEach { person ->
                val id = person.id as String
                val isSelected = id in selected
                list.appendChild(interestedRow(
                    photoUrl = (person.photoUrl as? String)?.let(::prefixServerOrigin),
                    name = (person.name as? String).orEmpty(),
                    location = (person.location as? String),
                    intro = (person.intro as? String),
                    enabled = true,
                    selectable = true,
                    selected = isSelected,
                    onFaceClick = {
                        openMiniProfile(
                            document.body,
                            (person.name as? String).orEmpty(),
                            (person.photoUrl as? String)?.let(::prefixServerOrigin),
                            (person.location as? String).orEmpty(),
                            (person.intro as? String).orEmpty(),
                            id,
                            router,
                        )
                    },
                ) {
                    if (isSelected) {
                        selected.remove(id)
                    } else if (selected.size >= maxOthers) {
                        toast(host, Town.t("maxPeopleToast"))
                    } else {
                        selected.add(id)
                    }
                    paint()
                })
            }
            if (people.isEmpty() && thing.interested != true) {
                list.appendChild(el("p", "hint", text = Town.t("noOneInterested")))
            }
        }
        body.appendChild(list)
        val plan = el("button", "home-pill primary interested-plan", text = planLabel())
        plan.setAttribute("type", "button")
        if (people.isEmpty() || sending) plan.asDynamic().disabled = true
        plan.onClick { noteStep = true; paint() }
        body.appendChild(plan)
    }

    paint()
    chrome.open(document.body) {
        http("GET", "/api/things/$thingId/interested?limit=50") { status, text ->
            loading = false
            if (!chrome.sheet.asDynamic().isConnected) return@http
            if (status == 200) {
                val arr = parseJson(text).people
                val list = mutableListOf<dynamic>()
                val length = arr.length as Int
                for (i in 0 until length) {
                    val person = arr[i]
                    if (me == null || (person.id as String) != me.id) list.add(person)
                }
                people = list
            }
            paint()
        }
    }
}

private fun interestedRow(
    photoUrl: String?,
    name: String,
    location: String?,
    intro: String? = null,
    enabled: Boolean,
    selectable: Boolean,
    selected: Boolean,
    onFaceClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): HTMLElement {
    val row = el("div", "interested-row")
    if (!enabled) row.asDynamic().classList.add("disabled")
    val face = personFace(photoUrl, name)
    if (onFaceClick != null) {
        face.asDynamic().classList.add("face-link")
        face.asDynamic().addEventListener("click", { event: dynamic ->
            event.stopPropagation()
            onFaceClick()
        })
    }
    row.appendChild(face)
    val info = el("div", "interested-info")
    info.appendChild(el("div", "interested-name", text = name))
    val secondary = listOf(location.orEmpty(), intro.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
    if (secondary.isNotBlank()) info.appendChild(el("div", "interested-location", text = secondary))
    row.appendChild(info)
    if (selectable) {
        val check = el("div", if (selected) "interested-check selected" else "interested-check")
        if (selected) check.asDynamic().innerHTML = "<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path fill=\"none\" stroke=\"currentColor\" stroke-width=\"3\" stroke-linecap=\"round\" stroke-linejoin=\"round\" d=\"M5 13l4 4L19 7\"/></svg>"
        row.appendChild(check)
    }
    row.onClick { if (enabled) onClick() }
    return row
}
