package quest.saigon.web

import quest.saigon.Limits
import quest.saigon.shared.js.JsSharedHolder
import quest.saigon.shared.js.launchAction
import quest.saigon.shared.js.observeState
import quest.saigon.shared.model.RoomActionDto
import quest.saigon.shared.model.RoomDto
import quest.saigon.shared.model.RoomMemberDto
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.store.RoomsStore
import web.html.HTMLElement
import web.window.window

private val roomsUiCleanups = mutableListOf<() -> Unit>()

internal fun clearRoomsUiEffects() {
    roomsUiCleanups.toList().forEach { it() }
    roomsUiCleanups.clear()
}

internal fun addRoomsUiCleanup(cleanup: () -> Unit) {
    roomsUiCleanups += cleanup
}

internal fun discoverRoomsRow(
    router: HistoryRouter,
    leadingCard: HTMLElement? = null,
    includeCreateCard: Boolean = true,
): HTMLElement {
    val section = el("section", "discover-rooms")
    val cards = el("div", "room-card-row")
    section.appendChild(cards)

    fun paint(rooms: List<RoomDto>) {
        cards.clear()
        if (leadingCard != null) cards.appendChild(leadingCard)
        else if (includeCreateCard) cards.appendChild(createRoomCard(section, router))
        rooms.take(Limits.ROOM_PAGE_SIZE).forEach { room -> cards.appendChild(discoverRoomCard(room, router)) }
    }

    val stop = observeState(JsSharedHolder.scope, JsSharedHolder.client.rooms.state) { state -> paint(state.rooms) }
    roomsUiCleanups += stop
    launchAction(JsSharedHolder.scope) { JsSharedHolder.client.rooms.loadFirst() }
    return section
}

internal fun miniProfileSharedRooms(userId: String, router: HistoryRouter): HTMLElement {
    val section = el("section", "community-panel mini-shared-rooms")
    section.asDynamic().hidden = true
    section.appendChild(el("h3", "profile-sheet-count", text = Town.t("sharedRooms")))
    val cards = el("div", "room-card-row")
    section.appendChild(cards)
    launchAction(JsSharedHolder.scope) {
        val res = JsSharedHolder.client.api.getUserSharedRooms(userId)
        if (res is ApiResult.Success && section.asDynamic().isConnected != false) {
            val rooms = res.value.rooms
            if (rooms.isNotEmpty()) {
                cards.clear()
                rooms.forEach { room -> cards.appendChild(discoverRoomCard(room, router)) }
                section.asDynamic().hidden = false
            }
        }
    }
    return section
}

internal fun locationRoomsSection(
    host: HTMLElement,
    router: HistoryRouter,
    locationName: String,
    placeId: String?,
    locationId: String?,
): Pair<HTMLElement, () -> Unit> {
    val section = el("section", "discover-rooms location-rooms")
    section.appendChild(el("h3", text = Town.t("rooms")))
    val cards = el("div", "room-card-row")
    section.appendChild(cards)
    val key = locationId?.takeIf { it.isNotBlank() }
        ?: placeId?.takeIf { it.isNotBlank() }
        ?: locationName.trim().lowercase()

    fun paint(state: quest.saigon.shared.store.RoomsUiState) {
        cards.clear()
        cards.appendChild(createRoomCard(host, router, locationName, placeId, locationId))
        if (state.locationRoomsKey != key) {
            if (state.isLoadingLocationRooms) cards.appendChild(el("p", "hint", Town.t("loading")))
            return
        }
        state.locationRooms.forEach { room -> cards.appendChild(discoverRoomCard(room, router)) }
        if (state.locationRooms.isEmpty() && state.isLoadingLocationRooms) cards.appendChild(el("p", "hint", Town.t("loading")))
    }

    val stop = observeState(JsSharedHolder.scope, JsSharedHolder.client.rooms.state, ::paint)
    launchAction(JsSharedHolder.scope) {
        JsSharedHolder.client.rooms.loadLocation(locationName, placeId, locationId)
    }
    return section to stop
}

private fun createRoomCard(
    host: HTMLElement,
    router: HistoryRouter,
    locationName: String = "",
    placeId: String? = null,
    locationId: String? = null,
): HTMLElement =
    el("button", "room-discover-card room-create-card") { card ->
        card.setAttribute("type", "button")
        card.setAttribute("aria-label", Town.t("createRoom"))
        card.appendChild(el("span", "room-create-mark", text = "+"))
        card.appendChild(el("strong", text = Town.t("createRoom")))
        card.onClick {
            if (Town.me == null) {
                showAuthDialog(host, onSuccess = { openRoomCreateDialog(host, router, locationName, placeId, locationId) })
            } else {
                openRoomCreateDialog(host, router, locationName, placeId, locationId)
            }
        }
    }

private fun discoverRoomCard(room: RoomDto, router: HistoryRouter): HTMLElement =
    el("button", "room-discover-card") { card ->
        card.setAttribute("type", "button")
        card.setAttribute("aria-label", RoomsStore.localizedName(room, Town.language))
        room.photoUrl?.takeIf { it.isNotBlank() }?.let { photoUrl ->
            val image = el("img", "room-discover-photo")
            image.setAttribute("src", prefixServerOrigin(photoUrl))
            image.setAttribute("alt", "")
            image.setAttribute("loading", "lazy")
            card.appendChild(image)
        }
        card.appendChild(el("span", "room-discover-shade"))
        card.appendChild(el("strong", "room-discover-name", RoomsStore.localizedName(room, Town.language)))
        val faces = el("span", "room-discover-faces")
        room.members.take(Limits.ROOM_CARD_MEMBER_LIMIT).forEach { member ->
            faces.appendChild(roomFace(member, "room-card-face"))
        }
        card.appendChild(faces)
        card.onClick { router.navigate("/rooms/${encodeQuery(room.id)}") }
    }

private fun roomFace(member: RoomMemberDto, className: String): HTMLElement {
    val face = el("span", className)
    val photoUrl = member.photoUrl?.takeIf { it.isNotBlank() }
    if (photoUrl != null) {
        val image = el("img")
        image.setAttribute("src", prefixServerOrigin(photoUrl))
        image.setAttribute("alt", "")
        face.appendChild(image)
    } else {
        face.textContent = member.name.take(1).uppercase()
    }
    return face
}

private fun openRoomCreateDialog(
    host: HTMLElement,
    router: HistoryRouter,
    locationName: String = "",
    placeId: String? = null,
    locationId: String? = null,
    existingRoom: RoomDto? = null,
) {
    if (host.asDynamic().querySelector(".room-create-dialog") != null) return
    val backdrop = el("div", "dialog-backdrop room-create-dialog")
    val dialog = el("section", "dialog room-create-form")
    dialog.appendChild(el("h2", text = Town.t(if (existingRoom == null) "createRoomTitle" else "editRoomTitle")))
    if (existingRoom == null) dialog.appendChild(el("p", "hint", Town.t("createRoomPrompt")))
    val nameLabel = el("label", "field")
    nameLabel.appendChild(el("span", text = Town.t("roomName")))
    val name = el("input")
    name.setAttribute("type", "text")
    name.setAttribute("maxlength", Limits.ROOM_NAME_MAX.toString())
    name.setAttribute("placeholder", Town.t("roomNameHint"))
    name.asDynamic().value = existingRoom?.name.orEmpty()
    nameLabel.appendChild(name)
    val descriptionLabel = el("label", "field")
    descriptionLabel.appendChild(el("span", text = Town.t("roomDescription")))
    val description = el("textarea")
    description.setAttribute("maxlength", Limits.ROOM_DESCRIPTION_MAX.toString())
    description.setAttribute("placeholder", Town.t("roomDescriptionHint"))
    description.asDynamic().value = existingRoom?.description.orEmpty()
    descriptionLabel.appendChild(description)
    val error = el("p", "form-error")
    error.asDynamic().hidden = true
    val actions = el("div", "dialog-actions")
    val cancel = el("button", "secondary", text = Town.t("cancel"))
    cancel.setAttribute("type", "button")
    cancel.onClick { backdrop.remove() }
    val create = el("button", "primary", text = Town.t(if (existingRoom == null) "createRoom" else "save"))
    create.setAttribute("type", "button")
    create.onClick {
        val roomName = (name.asDynamic().value as? String).orEmpty().trim()
        val roomDescription = (description.asDynamic().value as? String).orEmpty().trim()
        if (roomName.isBlank()) {
            error.textContent = Town.t("invalidRoom")
            error.asDynamic().hidden = false
            return@onClick
        }
        create.setAttribute("disabled", "disabled")
        launchAction(JsSharedHolder.scope) {
            val room = if (existingRoom == null) {
                JsSharedHolder.client.rooms.createRoom(roomName, roomDescription, locationName, placeId, locationId)
            } else {
                JsSharedHolder.client.rooms.editMyRoom(existingRoom.id, roomName, roomDescription)
            }
            if (room != null) {
                backdrop.remove()
                if (existingRoom == null) router.navigate("/rooms/${encodeQuery(room.id)}")
            } else {
                create.removeAttribute("disabled")
                error.textContent = JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable")
                error.asDynamic().hidden = false
            }
        }
    }
    actions.appendChild(cancel)
    actions.appendChild(create)
    dialog.appendChild(nameLabel)
    dialog.appendChild(descriptionLabel)
    dialog.appendChild(error)
    dialog.appendChild(actions)
    backdrop.appendChild(dialog)
    host.appendChild(backdrop)
    name.asDynamic().focus()
}

private fun openRoomActionDialog(host: HTMLElement, room: RoomDto, existingAction: RoomActionDto? = null) {
    if (host.asDynamic().querySelector(".room-action-dialog") != null) return
    val backdrop = el("div", "dialog-backdrop room-action-dialog")
    val dialog = el("section", "dialog room-action-form")
    dialog.appendChild(el("h2", text = Town.t(if (existingAction == null) "addRoomActionTitle" else "editRoomAction")))
    if (existingAction == null) dialog.appendChild(el("p", "hint", Town.t("addRoomActionHint")))
    val label = el("label", "field")
    label.appendChild(el("span", text = Town.t("addRoomAction")))
    val input = el("input")
    input.setAttribute("type", "text")
    input.setAttribute("maxlength", Limits.ROOM_ACTION_TEXT_MAX.toString())
    input.setAttribute("placeholder", Town.t("roomActionPlaceholder"))
    input.asDynamic().value = existingAction?.text.orEmpty()
    label.appendChild(input)
    val error = el("p", "form-error")
    error.asDynamic().hidden = true
    val actions = el("div", "dialog-actions")
    val cancel = el("button", "secondary", text = Town.t("cancel"))
    cancel.setAttribute("type", "button")
    cancel.onClick { backdrop.remove() }
    val save = el("button", "primary", text = Town.t(if (existingAction == null) "addRoomActionButton" else "save"))
    save.setAttribute("type", "button")
    save.onClick {
        val text = (input.asDynamic().value as? String).orEmpty().trim()
        if (text.isBlank()) {
            error.textContent = Town.t("invalidRoomAction")
            error.asDynamic().hidden = false
            return@onClick
        }
        save.setAttribute("disabled", "disabled")
        launchAction(JsSharedHolder.scope) {
            val updated = if (existingAction == null) {
                JsSharedHolder.client.rooms.addMyRoomAction(room.id, text)
            } else {
                JsSharedHolder.client.rooms.editMyRoomAction(room.id, existingAction.id, text)
            }
            if (updated != null) {
                backdrop.remove()
            } else {
                save.removeAttribute("disabled")
                error.textContent = JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable")
                error.asDynamic().hidden = false
            }
        }
    }
    actions.appendChild(cancel)
    actions.appendChild(save)
    dialog.appendChild(label)
    dialog.appendChild(error)
    dialog.appendChild(actions)
    backdrop.appendChild(dialog)
    host.appendChild(backdrop)
    input.asDynamic().focus()
}

internal fun roomsScreen(router: HistoryRouter, openedRoomId: String? = null): HTMLElement {
    val screen = el("section", "rooms-screen")
    val top = el("header", "rooms-screen-top")
    val backButton = el("button", "icon-btn rooms-back", text = "‹")
    backButton.setAttribute("type", "button")
    backButton.setAttribute("aria-label", Town.t("back"))
    backButton.onClick { router.back("/discover") }
    val title = el("h1", text = Town.t("rooms"))
    var activeRoomId = openedRoomId
    top.appendChild(backButton)
    top.appendChild(title)
    val sayComposer = el("div", "room-say-composer")
    val sayInput = el("input", "room-say-input")
    sayInput.setAttribute("type", "text")
    sayInput.setAttribute("maxlength", Limits.ROOM_MESSAGE_MAX.toString())
    sayInput.setAttribute("aria-label", Town.t("saySomethingInRoom", mapOf("name" to Town.t("rooms"))))
    val sayButton = el("button", "primary room-say-send", text = "➤")
    sayButton.setAttribute("type", "button")
    sayButton.setAttribute("aria-label", Town.t("send"))
    sayComposer.appendChild(sayInput)
    sayComposer.appendChild(sayButton)
    top.appendChild(sayComposer)
    val share = el("button", "icon-btn room-share")
    share.setAttribute("type", "button")
    share.setAttribute("aria-label", Town.t("copyLink"))
    share.asDynamic().innerHTML = """<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M10 13a5 5 0 0 0 7.07 0l3-3A5 5 0 0 0 13 2.93l-1.72 1.72m2.72 6.35a5 5 0 0 0-7.07 0l-3 3A5 5 0 0 0 11 21.07l1.72-1.72" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>"""
    share.onClick { activeRoomId?.let { copyLink(screen, "/rooms/${encodeQuery(it)}") } }
    top.appendChild(share)
    val pager = el("div", "rooms-pager")
    screen.appendChild(pager)
    screen.appendChild(top)

    val selectedUserIds = mutableSetOf<String>()
    val selectedActionIds = mutableSetOf<String>()
    var dragPointerId: Double? = null
    var dragStartX = 0.0
    var dragStartScroll = 0.0
    var dragStartPage = 0
    var dragLastX = 0.0
    var dragLastTime = 0.0
    var dragVelocity = 0.0
    var dragMoved = false
    var settleWasInterrupted = false
    var settleFrame: Int? = null
    var virtualOffset = 0.0
    var suppressClickUntil = 0.0
    fun currentTime(): Double = num(window.asDynamic().performance.now())

    fun updateSayComposer(rooms: List<RoomDto>) {
        val room = rooms.firstOrNull { it.id == activeRoomId }
        sayComposer.asDynamic().hidden = room?.joined != true
        val roomName = room?.let { RoomsStore.localizedName(it, Town.language) } ?: Town.t("rooms")
        val placeholder = Town.t("saySomethingInRoom", mapOf("name" to roomName))
        sayInput.setAttribute("placeholder", placeholder)
        sayInput.setAttribute("aria-label", placeholder)
    }

    fun sendRoomMessage() {
        val room = JsSharedHolder.client.rooms.state.value.rooms.firstOrNull { it.id == activeRoomId } ?: return
        val text = (sayInput.asDynamic().value as? String).orEmpty().trim()
        if (text.isEmpty() || sayButton.asDynamic().disabled == true) return
        if (Town.me == null) {
            showAuthDialog(screen, onSuccess = { sendRoomMessage() })
            return
        }
        sayInput.asDynamic().disabled = true
        sayButton.asDynamic().disabled = true
        launchAction(JsSharedHolder.scope) {
            if (JsSharedHolder.client.rooms.say(room.id, text)) {
                sayInput.asDynamic().value = ""
                sayButton.asDynamic().classList.remove("is-visible")
                toast(screen, Town.t("roomMessageSent"))
            } else {
                toast(screen, JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable"))
            }
            sayInput.asDynamic().disabled = false
            sayButton.asDynamic().disabled = false
        }
    }

    sayInput.asDynamic().addEventListener("input", {
        sayButton.asDynamic().classList.toggle("is-visible", (sayInput.asDynamic().value as? String).orEmpty().isNotBlank())
    })
    sayInput.asDynamic().addEventListener("keydown", { event: dynamic ->
        if (event.key == "Enter") {
            event.preventDefault()
            sendRoomMessage()
        }
    })
    sayButton.onClick { sendRoomMessage() }

    fun cancelSettle(resetTransform: Boolean = false) {
        settleFrame?.let { window.asDynamic().cancelAnimationFrame(it) }
        settleFrame = null
        pager.asDynamic().classList.remove("is-settling")
        if (resetTransform) {
            pager.asDynamic().style.transform = ""
            virtualOffset = num(pager.asDynamic().scrollLeft)
        }
    }

    fun applyPagerOffset(offset: Double) {
        val width = num(pager.asDynamic().clientWidth)
        val maxScroll = (num(pager.asDynamic().scrollWidth) - width).coerceAtLeast(0.0)
        virtualOffset = offset
        when {
            offset < 0.0 -> {
                pager.asDynamic().scrollLeft = 0
                pager.asDynamic().style.transform = "translate3d(${(-offset * 0.35)}px, 0, 0)"
            }
            offset > maxScroll -> {
                pager.asDynamic().scrollLeft = maxScroll
                pager.asDynamic().style.transform = "translate3d(${(-(offset - maxScroll) * 0.35)}px, 0, 0)"
            }
            else -> {
                pager.asDynamic().scrollLeft = offset
                pager.asDynamic().style.transform = ""
            }
        }
    }

    fun settleTo(targetPage: Int, width: Double) {
        cancelSettle()
        pager.asDynamic().classList.remove("is-dragging")
        pager.asDynamic().classList.add("is-settling")
        val origin = virtualOffset
        val target = targetPage * width
        val started = currentTime()
        fun frame() {
            val t = ((currentTime() - started) / 280.0).coerceIn(0.0, 1.0)
            val eased = 1.0 - (1.0 - t) * (1.0 - t)
            applyPagerOffset(origin + (target - origin) * eased)
            if (t < 1.0) {
                settleFrame = num(window.asDynamic().requestAnimationFrame { frame() }).toInt()
            } else {
                settleFrame = null
                applyPagerOffset(target)
                pager.asDynamic().style.transform = ""
                pager.asDynamic().classList.remove("is-settling")
            }
        }
        frame()
    }

    fun roomSlide(room: RoomDto): HTMLElement {
        val slide = el("article", "room-slide")
        slide.setAttribute("data-room-id", room.id)
        room.photoUrl?.takeIf { it.isNotBlank() }?.let { photoUrl ->
            val image = el("img", "room-screen-photo")
            image.setAttribute("src", prefixServerOrigin(photoUrl))
            image.setAttribute("alt", "")
            image.setAttribute("draggable", "false")
            slide.appendChild(image)
        }
        slide.appendChild(el("div", "room-screen-shade"))
        val people = el("div", "room-screen-people")
        var refreshSelection: () -> Unit = {}
        val actionBubbles = mutableListOf<Pair<String, HTMLElement>>()
        room.members.take(Limits.ROOM_SCREEN_MEMBER_LIMIT).forEachIndexed { index, member ->
            val person = roomPerson(
                member,
                index,
                room.id,
                selectedUserIds,
                onClick = {
                    if (activeRoomId == room.id && member.id != Town.me?.id) {
                        if (!selectedUserIds.add(member.id)) selectedUserIds.remove(member.id)
                        refreshSelection()
                    }
                },
                onRename = {
                    if (activeRoomId == room.id && member.id == Town.me?.id) openRoomMemberNameDialog(screen, room.id, member)
                },
            )
            people.appendChild(person)
        }
        val bottom = el("div", "room-screen-bottom")
        val ledger = el("div", "room-selection-ledger")
        val description = RoomsStore.localizedDescription(room, Town.language)
        bottom.appendChild(ledger)
        if (description.isNotBlank()) bottom.appendChild(el("p", "room-screen-description", description))
        val action = el("button", "primary room-screen-action")
        action.setAttribute("type", "button")
        bottom.appendChild(action)
        refreshSelection = {
            ledger.clear()
            room.members.filter { it.id in selectedUserIds }.forEach { member ->
                val profile = el("button", "room-selection-profile")
                profile.setAttribute("type", "button")
                profile.setAttribute("aria-label", member.name)
                profile.setAttribute("title", member.name)
                profile.appendChild(roomFace(member, "room-selection-face"))
                profile.onClick {
                    openMiniProfile(
                        screen,
                        member.name,
                        member.photoUrl?.let(::prefixServerOrigin),
                        userId = member.id,
                        router = router,
                    )
                }
                ledger.appendChild(profile)
            }
            if (selectedUserIds.isNotEmpty()) {
                ledger.appendChild(el("strong", text = selectedUserIds.size.toString()))
            }
            actionBubbles.forEach { (id, bubble) ->
                bubble.asDynamic().classList.toggle("selected", id in selectedActionIds)
            }
            action.textContent = when {
                selectedUserIds.isNotEmpty() -> Town.t("startRoomChat")
                room.joined -> Town.t("leaveRoom")
                else -> Town.t("enterRoom")
            }
        }
        val actionLayer = el("div", "room-screen-actions")
        room.actions.forEachIndexed { index, roomAction ->
            val bubble = el("button", "room-action-bubble", text = RoomsStore.localizedText(roomAction, Town.language))
            bubble.setAttribute("type", "button")
            bubble.setAttribute("aria-pressed", (roomAction.id in selectedActionIds).toString())
            val seed = kotlin.math.abs(roomAction.id.hashCode())
            val left = (8 + (seed + index * 29) % 46).coerceIn(8, 54)
            val top = 18 + (seed / 113 + index * 23) % 48
            bubble.asDynamic().style.left = "${left}%"
            bubble.asDynamic().style.top = "${top}%"
            bubble.onClick {
                if (activeRoomId != room.id) return@onClick
                if (!selectedActionIds.add(roomAction.id)) selectedActionIds.remove(roomAction.id)
                bubble.asDynamic().setAttribute("aria-pressed", (roomAction.id in selectedActionIds).toString())
                refreshSelection()
            }
            actionBubbles += roomAction.id to bubble
            actionLayer.appendChild(bubble)
        }
        slide.appendChild(actionLayer)
        action.onClick {
            if (activeRoomId != room.id) return@onClick
            if (selectedUserIds.isNotEmpty()) {
                if (Town.me == null) {
                    showAuthDialog(screen, onSuccess = { action.click() })
                    return@onClick
                }
                action.setAttribute("disabled", "disabled")
                launchAction(JsSharedHolder.scope) {
                    when (val result = JsSharedHolder.client.rooms.startChat(room.id, selectedUserIds.toList(), selectedActionIds.toList())) {
                        is ApiResult.Success -> router.navigate("/messages/${encodeQuery(result.value.id)}")
                        is ApiResult.Failure -> {
                            action.removeAttribute("disabled")
                            toast(screen, result.message)
                        }
                    }
                }
            } else {
                if (Town.me == null) {
                    showAuthDialog(screen, onSuccess = { action.click() })
                    return@onClick
                }
                action.setAttribute("disabled", "disabled")
                launchAction(JsSharedHolder.scope) {
                    val updated = JsSharedHolder.client.rooms.toggleMembership(room.id, room.joined)
                    if (updated == null) {
                        action.removeAttribute("disabled")
                        toast(screen, JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable"))
                    }
                }
            }
        }
        slide.appendChild(people)
        slide.appendChild(bottom)
        slide.asDynamic().addEventListener("click", { event: dynamic ->
            if (activeRoomId != room.id || Town.me?.id != room.createdBy) return@addEventListener
            val target = event.target
            if (target != null && target.closest != undefined &&
                target.closest("button, a, input, textarea, select, [contenteditable='true']") != null
            ) return@addEventListener
            if (room.actions.size >= Limits.ROOM_ACTION_LIMIT) {
                toast(screen, Town.t("roomActionsFull"))
            } else {
                openRoomActionDialog(screen, room)
            }
        })
        refreshSelection()
        return slide
    }

    fun paint(rooms: List<RoomDto>, isLoading: Boolean) {
        cancelSettle(resetTransform = true)
        dragPointerId = null
        dragMoved = false
        settleWasInterrupted = false
        pager.asDynamic().classList.remove("is-dragging")
        val previousId = activeRoomId
        pager.clear()
        rooms.forEach { pager.appendChild(roomSlide(it)) }
        val index = rooms.indexOfFirst { it.id == previousId }.let { found -> if (found >= 0) found else 0 }
        if (rooms.isNotEmpty()) {
            activeRoomId = rooms[index].id
            pager.asDynamic().scrollLeft = index * num(pager.asDynamic().clientWidth)
            virtualOffset = num(pager.asDynamic().scrollLeft)
        }
        title.textContent = activeRoomId?.let { id ->
            rooms.firstOrNull { it.id == id }?.let { RoomsStore.localizedName(it, Town.language) }
        } ?: Town.t("rooms")
        updateSayComposer(rooms)
        if (rooms.isEmpty()) {
            pager.appendChild(el("p", "rooms-empty", Town.t(if (isLoading) "loading" else "noRooms")))
        }
        if (rooms.isNotEmpty()) JsSharedHolder.client.rooms.loadMoreIfNeeded(index)
    }

    pager.asDynamic().onscroll = {
        val rooms = JsSharedHolder.client.rooms.state.value.rooms
        val width = num(pager.asDynamic().clientWidth)
        if (settleFrame == null && dragPointerId == null) virtualOffset = num(pager.asDynamic().scrollLeft)
        if (width > 0 && rooms.isNotEmpty()) {
            val index = (num(pager.asDynamic().scrollLeft) / width + 0.5).toInt().coerceIn(0, rooms.lastIndex)
            val nextId = rooms[index].id
            if (nextId != activeRoomId) {
                activeRoomId = nextId
                selectedUserIds.clear()
                selectedActionIds.clear()
                title.textContent = RoomsStore.localizedName(rooms[index], Town.language)
                updateSayComposer(rooms)
                val selection = pager.asDynamic().querySelectorAll(".room-selection-ledger")
                for (i in 0 until (selection.length as Int)) selection[i].textContent = ""
                val selectedPeople = pager.asDynamic().querySelectorAll(".room-person.selected")
                for (i in 0 until (selectedPeople.length as Int)) selectedPeople[i].classList.remove("selected")
                val selectedActions = pager.asDynamic().querySelectorAll(".room-action-bubble.selected")
                for (i in 0 until (selectedActions.length as Int)) selectedActions[i].classList.remove("selected")
                val buttons = pager.asDynamic().querySelectorAll(".room-screen-action")
                for (i in 0 until (buttons.length as Int)) {
                    val room = rooms.getOrNull(i) ?: continue
                    buttons[i].textContent = Town.t(if (room.joined) "leaveRoom" else "enterRoom")
                }
            }
            JsSharedHolder.client.rooms.loadMoreIfNeeded(index)
        }
    }

    pager.asDynamic().addEventListener("pointerdown", { event: dynamic ->
        if (event.pointerType != "mouse" || num(event.button).toInt() != 0) return@addEventListener
        val target = event.target
        if (target != null && target.closest != undefined &&
            target.closest("button, a, input, textarea, select, [contenteditable='true']") != null
        ) return@addEventListener
        settleWasInterrupted = settleFrame != null
        if (settleWasInterrupted) {
            dragStartScroll = virtualOffset
            cancelSettle()
            pager.asDynamic().classList.add("is-dragging")
        } else {
            dragStartScroll = num(pager.asDynamic().scrollLeft)
            virtualOffset = dragStartScroll
        }
        dragPointerId = num(event.pointerId)
        dragStartX = num(event.clientX)
        dragLastX = dragStartX
        dragLastTime = num(event.timeStamp)
        dragVelocity = 0.0
        val width = num(pager.asDynamic().clientWidth)
        val rooms = JsSharedHolder.client.rooms.state.value.rooms
        dragStartPage = if (width > 0.0 && rooms.isNotEmpty()) {
            (dragStartScroll / width + 0.5).toInt().coerceIn(0, rooms.lastIndex)
        } else {
            0
        }
        dragMoved = false
    })
    pager.asDynamic().addEventListener("pointermove", { event: dynamic ->
        if (dragPointerId != num(event.pointerId)) return@addEventListener
        val deltaX = num(event.clientX) - dragStartX
        if (!dragMoved) {
            if (kotlin.math.abs(deltaX) < 6) return@addEventListener
            dragMoved = true
            if (pager.asDynamic().setPointerCapture != undefined) pager.asDynamic().setPointerCapture(event.pointerId)
        }
        pager.asDynamic().classList.add("is-dragging")
        val x = num(event.clientX)
        val time = num(event.timeStamp)
        val dt = (time - dragLastTime).coerceAtLeast(1.0)
        dragVelocity = (x - dragLastX) / dt
        dragLastX = x
        dragLastTime = time
        applyPagerOffset(dragStartScroll - deltaX)
        event.preventDefault()
    })
    val finishMouseDrag = { event: dynamic ->
        if (dragPointerId == num(event.pointerId)) {
            dragPointerId = null
            val moved = dragMoved
            if (moved || settleWasInterrupted) {
                val width = num(pager.asDynamic().clientWidth)
                val rooms = JsSharedHolder.client.rooms.state.value.rooms
                if (width > 0.0 && rooms.isNotEmpty()) {
                    val targetPage = if (kotlin.math.abs(dragVelocity) > 0.45) {
                        (dragStartPage + (if (dragVelocity < 0.0) 1 else -1)).coerceIn(0, rooms.lastIndex)
                    } else {
                        (virtualOffset / width + 0.5).toInt().coerceIn(0, rooms.lastIndex)
                    }
                    if (moved) suppressClickUntil = currentTime() + 500.0
                    settleTo(targetPage, width)
                } else {
                    cancelSettle(resetTransform = true)
                }
            } else {
                pager.asDynamic().classList.remove("is-dragging")
            }
            dragMoved = false
            settleWasInterrupted = false
        }
    }
    pager.asDynamic().addEventListener("click", { event: dynamic ->
        if (num(event.detail) > 0.0 && currentTime() <= suppressClickUntil) {
            event.preventDefault()
            event.stopPropagation()
            suppressClickUntil = 0.0
        }
    }, true)
    pager.asDynamic().addEventListener("pointerup", finishMouseDrag)
    pager.asDynamic().addEventListener("pointercancel", finishMouseDrag)
    pager.asDynamic().addEventListener("lostpointercapture", finishMouseDrag)

    val stopObserve = observeState(JsSharedHolder.scope, JsSharedHolder.client.rooms.state) { state ->
        if (screen.asDynamic().isConnected != false) paint(state.rooms, state.isLoading)
    }
    roomsUiCleanups += stopObserve
    launchAction(JsSharedHolder.scope) {
        JsSharedHolder.client.rooms.loadFirst(openedRoomId)
    }
    val photoTimer = window.asDynamic().setInterval({
        if (screen.asDynamic().isConnected == false) return@setInterval
        val roomId = activeRoomId ?: return@setInterval
        val room = JsSharedHolder.client.rooms.state.value.rooms.firstOrNull { it.id == roomId }
        if (room != null && room.photoUrl.isNullOrBlank() && !room.photoBlocked) {
            launchAction(JsSharedHolder.scope) { JsSharedHolder.client.rooms.getRoom(roomId) }
        }
    }, 4_000)
    roomsUiCleanups += { window.asDynamic().clearInterval(photoTimer) }
    return screen
}

private fun roomPerson(
    member: RoomMemberDto,
    index: Int,
    roomId: String,
    selectedUserIds: Set<String>,
    onClick: () -> Unit,
    onRename: () -> Unit,
): HTMLElement {
    val person = el("button", "room-person")
    person.setAttribute("type", "button")
    person.setAttribute("aria-label", member.name)
    val seed = member.id.hashCode() and 0x7fffffff
    val left = 8 + (seed + index * 19) % 80
    val top = 18 + (seed / 11 + index * 13) % 48
    person.asDynamic().style.left = "${left}%"
    person.asDynamic().style.top = "${top}%"
    person.asDynamic().style.setProperty("--person-delay", "${index * -170}ms")
    person.setAttribute("data-room-person", roomId)
    if (member.id in selectedUserIds) person.asDynamic().classList.add("selected")
    if (member.id == Town.me?.id) {
        person.asDynamic().classList.add("room-person-self")
        person.setAttribute("aria-disabled", "true")
    } else {
        person.onClick {
            onClick()
            person.asDynamic().classList.toggle("selected", member.id in selectedUserIds)
        }
    }
    person.appendChild(roomFace(member, "room-person-face"))
    val name = el("span", "room-person-name", member.name)
    if (member.id == Town.me?.id) {
        name.asDynamic().addEventListener("click", { event: dynamic ->
            event.stopPropagation()
            onRename()
        })
    }
    person.appendChild(name)
    member.userName?.let { mainName -> person.appendChild(el("small", "room-person-main-name", mainName)) }
    return person
}

private fun openRoomMemberNameDialog(host: HTMLElement, roomId: String, member: RoomMemberDto) {
    val overlay = el("div", "dialog-backdrop room-member-name-dialog-backdrop")
    val modal = el("section", "dialog room-member-name-dialog")
    modal.setAttribute("role", "dialog")
    modal.setAttribute("aria-modal", "true")
    modal.appendChild(el("h2", text = Town.t("roomRenameMember")))
    val mainName = Town.me?.name.orEmpty()
    modal.appendChild(el("p", "hint", Town.t("roomMainName", mapOf("name" to mainName))))
    val input = el("input")
    input.setAttribute("type", "text")
    input.setAttribute("maxlength", Limits.ROOM_MEMBER_NAME_MAX.toString())
    input.setAttribute("value", member.name)
    input.setAttribute("placeholder", Town.t("roomNameInRoom"))
    input.setAttribute("aria-label", Town.t("roomNameInRoom"))
    modal.appendChild(input)
    val actions = el("div", "dialog-actions")
    val save = el("button", "primary", text = Town.t("saveRoomMemberName"))
    save.setAttribute("type", "button")
    save.onClick {
        val name = (input.asDynamic().value as? String).orEmpty().trim()
        if (name.isBlank()) {
            toast(host, Town.t("invalidRoomMemberName"))
            return@onClick
        }
        save.setAttribute("disabled", "disabled")
        launchAction(JsSharedHolder.scope) {
            if (JsSharedHolder.client.rooms.updateMyMemberName(roomId, name)) overlay.remove()
            else {
                save.removeAttribute("disabled")
                toast(host, JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable"))
            }
        }
    }
    val reset = el("button", "secondary", text = Town.t("clearRoomMemberName"))
    reset.setAttribute("type", "button")
    reset.onClick {
        launchAction(JsSharedHolder.scope) {
            if (JsSharedHolder.client.rooms.updateMyMemberName(roomId, "")) overlay.remove()
            else toast(host, JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable"))
        }
    }
    val cancel = el("button", "secondary", text = Town.t("cancel"))
    cancel.setAttribute("type", "button")
    cancel.onClick { overlay.remove() }
    actions.appendChild(cancel)
    actions.appendChild(reset)
    actions.appendChild(save)
    modal.appendChild(actions)
    overlay.appendChild(modal)
    overlay.closeOnOutsideClick { overlay.remove() }
    host.appendChild(overlay)
    input.asDynamic().focus()
}

internal fun myRoomsScreen(router: HistoryRouter): HTMLElement {
    val shell = el("section", "shell page-shell")
    shell.appendChild(pageHead(router, Town.t("myRooms"), showProfile = false))
    val body = el("div", "page-body")
    val list = el("div", "my-rooms-list")
    body.appendChild(list)
    shell.appendChild(body)

    fun paint(state: quest.saigon.shared.store.RoomsUiState) {
        list.clear()
        if (state.myRooms.isEmpty()) {
            list.appendChild(el("p", "hint", Town.t(if (state.isLoadingMine) "loading" else "noMyRooms")))
        }
        state.myRooms.forEach { room ->
            list.appendChild(myRoomRow(
                room,
                router,
                deleting = room.id in state.deletingRoomIds,
                onEdit = { openRoomCreateDialog(shell, router, existingRoom = room) },
                onEditAction = { action -> openRoomActionDialog(shell, room, action) },
                onDeleteAction = { action ->
                    confirmDialog(shell, Town.t("deleteRoomActionAsk"), Town.t("deleteRoomActionHint"), Town.t("delete")) {
                        launchAction(JsSharedHolder.scope) {
                            if (JsSharedHolder.client.rooms.deleteMyRoomAction(room.id, action.id) == null) {
                                toast(shell, JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable"))
                            }
                        }
                    }
                },
                onDelete = {
                confirmDialog(shell, Town.t("deleteRoomAsk"), Town.t("deleteRoomHint"), Town.t("delete")) {
                    launchAction(JsSharedHolder.scope) {
                        if (!JsSharedHolder.client.rooms.deleteMyRoom(room.id)) {
                            toast(shell, JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable"))
                        }
                    }
                }
                },
            ))
        }
    }

    val stopObserve = observeState(JsSharedHolder.scope, JsSharedHolder.client.rooms.state, ::paint)
    roomsUiCleanups += stopObserve
    launchAction(JsSharedHolder.scope) { JsSharedHolder.client.rooms.loadMine() }
    return shell
}

internal fun roomsPreview(router: HistoryRouter): HTMLElement {
    val section = el("section", "posts-preview")
    val head = el("div", "section-head")
    head.appendChild(el("h3", text = Town.t("myRooms")))
    val seeAll = el("button", "see-all", text = Town.t("seeAll"))
    seeAll.setAttribute("type", "button")
    seeAll.asDynamic().hidden = true
    seeAll.onClick { go(router, "/profile/rooms") }
    head.appendChild(seeAll)
    section.appendChild(head)
    val list = el("div", "my-rooms-list")
    section.appendChild(list)

    fun paint(state: quest.saigon.shared.store.RoomsUiState) {
        list.clear()
        seeAll.asDynamic().hidden = state.myRooms.isEmpty()
        if (state.myRooms.isEmpty()) {
            list.appendChild(el("p", "hint", Town.t(if (state.isLoadingMine) "loading" else "noMyRooms")))
        }
        state.myRooms.take(3).forEach { room -> list.appendChild(myRoomRow(room, router)) }
    }

    val stopObserve = observeState(JsSharedHolder.scope, JsSharedHolder.client.rooms.state, ::paint)
    roomsUiCleanups += stopObserve
    paint(JsSharedHolder.client.rooms.state.value)
    launchAction(JsSharedHolder.scope) { JsSharedHolder.client.rooms.loadMine() }
    return section
}

private fun myRoomRow(
    room: RoomDto,
    router: HistoryRouter,
    deleting: Boolean = false,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onEditAction: ((RoomActionDto) -> Unit)? = null,
    onDeleteAction: ((RoomActionDto) -> Unit)? = null,
): HTMLElement {
    val row = el("article", "my-room-row")
    val heading = el("div", "my-room-heading")
    val open = el("button", "my-room-open")
    open.setAttribute("type", "button")
    room.photoUrl?.takeIf { it.isNotBlank() }?.let { photoUrl ->
        val image = el("img", "my-room-photo")
        image.setAttribute("src", prefixServerOrigin(photoUrl))
        image.setAttribute("alt", "")
        open.appendChild(image)
    }
    open.appendChild(el("strong", text = RoomsStore.localizedName(room, Town.language)))
    open.onClick { router.navigate("/rooms/${encodeQuery(room.id)}") }
    heading.appendChild(open)
    if (onEdit != null) {
        val edit = el("button", "tiny secondary", text = Town.t("edit"))
        edit.setAttribute("type", "button")
        edit.onClick(onEdit)
        heading.appendChild(edit)
    }
    if (onDelete != null) {
        val remove = el("button", "tiny danger", text = Town.t("delete"))
        remove.setAttribute("type", "button")
        if (deleting) remove.setAttribute("disabled", "disabled")
        remove.asDynamic().addEventListener("click", { event: dynamic -> event.stopPropagation() })
        remove.onClick(onDelete)
        heading.appendChild(remove)
    }
    row.appendChild(heading)
    if (onEditAction != null || onDeleteAction != null) {
        val actionList = el("div", "my-room-action-list")
        if (room.actions.isNotEmpty()) actionList.appendChild(el("strong", text = Town.t("roomActions")))
        room.actions.forEach { action ->
            val actionRow = el("div", "my-room-action")
            actionRow.appendChild(el("span", text = RoomsStore.localizedText(action, Town.language)))
            onEditAction?.let { editAction ->
                val edit = el("button", "tiny secondary", text = Town.t("edit"))
                edit.setAttribute("type", "button")
                edit.onClick { editAction(action) }
                actionRow.appendChild(edit)
            }
            onDeleteAction?.let { deleteAction ->
                val remove = el("button", "tiny danger", text = Town.t("delete"))
                remove.setAttribute("type", "button")
                remove.onClick { deleteAction(action) }
                actionRow.appendChild(remove)
            }
            actionList.appendChild(actionRow)
        }
        if (room.actions.isNotEmpty()) row.appendChild(actionList)
    }
    return row
}
