package quest.saigon.web

import quest.saigon.Limits
import quest.saigon.shared.js.JsSharedHolder
import quest.saigon.shared.js.launchAction
import quest.saigon.shared.js.observeState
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

internal fun discoverRoomsRow(router: HistoryRouter): HTMLElement {
    val section = el("section", "discover-rooms")
    val cards = el("div", "room-card-row")
    section.appendChild(cards)

    fun paint(rooms: List<RoomDto>) {
        cards.clear()
        cards.appendChild(createRoomCard(section, router))
        rooms.take(Limits.ROOM_PAGE_SIZE).forEach { room -> cards.appendChild(discoverRoomCard(room, router)) }
    }

    val stop = observeState(JsSharedHolder.scope, JsSharedHolder.client.rooms.state) { state -> paint(state.rooms) }
    roomsUiCleanups += stop
    launchAction(JsSharedHolder.scope) { JsSharedHolder.client.rooms.loadFirst() }
    return section
}

private fun createRoomCard(host: HTMLElement, router: HistoryRouter): HTMLElement =
    el("button", "room-discover-card room-create-card") { card ->
        card.setAttribute("type", "button")
        card.setAttribute("aria-label", Town.t("createRoom"))
        card.appendChild(el("span", "room-create-mark", text = "+"))
        card.appendChild(el("strong", text = Town.t("createRoom")))
        card.onClick {
            if (Town.me == null) {
                showAuthDialog(host, onSuccess = { openRoomCreateDialog(host, router) })
            } else {
                openRoomCreateDialog(host, router)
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

private fun openRoomCreateDialog(host: HTMLElement, router: HistoryRouter) {
    if (host.asDynamic().querySelector(".room-create-dialog") != null) return
    val backdrop = el("div", "dialog-backdrop room-create-dialog")
    val dialog = el("section", "dialog room-create-form")
    dialog.appendChild(el("h2", text = Town.t("createRoomTitle")))
    dialog.appendChild(el("p", "hint", Town.t("createRoomPrompt")))
    val nameLabel = el("label", "field")
    nameLabel.appendChild(el("span", text = Town.t("roomName")))
    val name = el("input")
    name.setAttribute("type", "text")
    name.setAttribute("maxlength", Limits.ROOM_NAME_MAX.toString())
    name.setAttribute("placeholder", Town.t("roomNameHint"))
    nameLabel.appendChild(name)
    val descriptionLabel = el("label", "field")
    descriptionLabel.appendChild(el("span", text = Town.t("roomDescription")))
    val description = el("textarea")
    description.setAttribute("maxlength", Limits.ROOM_DESCRIPTION_MAX.toString())
    description.setAttribute("placeholder", Town.t("roomDescriptionHint"))
    descriptionLabel.appendChild(description)
    val error = el("p", "form-error")
    error.asDynamic().hidden = true
    val actions = el("div", "dialog-actions")
    val cancel = el("button", "secondary", text = Town.t("cancel"))
    cancel.setAttribute("type", "button")
    cancel.onClick { backdrop.remove() }
    val create = el("button", "primary", text = Town.t("createRoom"))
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
            val room = JsSharedHolder.client.rooms.createRoom(roomName, roomDescription)
            if (room != null) {
                backdrop.remove()
                router.navigate("/rooms/${encodeQuery(room.id)}")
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

internal fun roomsScreen(router: HistoryRouter, openedRoomId: String? = null): HTMLElement {
    val screen = el("section", "rooms-screen")
    val top = el("header", "rooms-screen-top")
    val backButton = el("button", "icon-btn rooms-back", text = "‹")
    backButton.setAttribute("type", "button")
    backButton.setAttribute("aria-label", Town.t("back"))
    backButton.onClick { back(router) }
    val title = el("h1", text = Town.t("rooms"))
    top.appendChild(backButton)
    top.appendChild(title)
    val pager = el("div", "rooms-pager")
    screen.appendChild(pager)
    screen.appendChild(top)

    var activeRoomId = openedRoomId
    val selectedUserIds = mutableSetOf<String>()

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
        room.members.take(Limits.ROOM_SCREEN_MEMBER_LIMIT).forEachIndexed { index, member ->
            val person = roomPerson(member, index, room.id, selectedUserIds) {
                if (activeRoomId == room.id && member.id != Town.me?.id) {
                    if (!selectedUserIds.add(member.id)) selectedUserIds.remove(member.id)
                    refreshSelection()
                }
            }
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
            if (selectedUserIds.isNotEmpty()) ledger.appendChild(el("strong", text = selectedUserIds.size.toString()))
            action.textContent = when {
                selectedUserIds.isNotEmpty() -> Town.t("startRoomChat")
                room.joined -> Town.t("leaveRoom")
                else -> Town.t("enterRoom")
            }
        }
        action.onClick {
            if (activeRoomId != room.id) return@onClick
            if (selectedUserIds.isNotEmpty()) {
                if (Town.me == null) {
                    showAuthDialog(screen, onSuccess = { action.click() })
                    return@onClick
                }
                action.setAttribute("disabled", "disabled")
                launchAction(JsSharedHolder.scope) {
                    when (val result = JsSharedHolder.client.rooms.startChat(room.id, selectedUserIds.toList())) {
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
        refreshSelection()
        return slide
    }

    fun paint(rooms: List<RoomDto>, isLoading: Boolean) {
        val previousId = activeRoomId
        pager.clear()
        rooms.forEach { pager.appendChild(roomSlide(it)) }
        val index = rooms.indexOfFirst { it.id == previousId }.let { found -> if (found >= 0) found else 0 }
        if (rooms.isNotEmpty()) {
            activeRoomId = rooms[index].id
            pager.asDynamic().scrollLeft = index * num(pager.asDynamic().clientWidth)
        }
        title.textContent = activeRoomId?.let { id ->
            rooms.firstOrNull { it.id == id }?.let { RoomsStore.localizedName(it, Town.language) }
        } ?: Town.t("rooms")
        if (rooms.isEmpty()) {
            pager.appendChild(el("p", "rooms-empty", Town.t(if (isLoading) "loading" else "noRooms")))
        }
        if (rooms.isNotEmpty()) JsSharedHolder.client.rooms.loadMoreIfNeeded(index)
    }

    pager.asDynamic().onscroll = {
        val rooms = JsSharedHolder.client.rooms.state.value.rooms
        val width = num(pager.asDynamic().clientWidth)
        if (width > 0 && rooms.isNotEmpty()) {
            val index = (num(pager.asDynamic().scrollLeft) / width + 0.5).toInt().coerceIn(0, rooms.lastIndex)
            val nextId = rooms[index].id
            if (nextId != activeRoomId) {
                activeRoomId = nextId
                selectedUserIds.clear()
                title.textContent = RoomsStore.localizedName(rooms[index], Town.language)
                val selection = pager.asDynamic().querySelectorAll(".room-selection-ledger")
                for (i in 0 until (selection.length as Int)) selection[i].textContent = ""
                val selectedPeople = pager.asDynamic().querySelectorAll(".room-person.selected")
                for (i in 0 until (selectedPeople.length as Int)) selectedPeople[i].classList.remove("selected")
                val buttons = pager.asDynamic().querySelectorAll(".room-screen-action")
                for (i in 0 until (buttons.length as Int)) {
                    val room = rooms.getOrNull(i) ?: continue
                    buttons[i].textContent = Town.t(if (room.joined) "leaveRoom" else "enterRoom")
                }
            }
            JsSharedHolder.client.rooms.loadMoreIfNeeded(index)
        }
    }

    var dragPointerId: Double? = null
    var dragStartX = 0.0
    var dragStartScroll = 0.0
    var dragMoved = false
    pager.asDynamic().addEventListener("pointerdown", { event: dynamic ->
        if (event.pointerType != "mouse" || num(event.button).toInt() != 0) return@addEventListener
        val target = event.target
        if (target != null && target.closest != undefined &&
            target.closest("button, a, input, textarea, select, [contenteditable='true']") != null
        ) return@addEventListener
        dragPointerId = num(event.pointerId)
        dragStartX = num(event.clientX)
        dragStartScroll = num(pager.asDynamic().scrollLeft)
        dragMoved = false
        if (pager.asDynamic().setPointerCapture != undefined) pager.asDynamic().setPointerCapture(event.pointerId)
    })
    pager.asDynamic().addEventListener("pointermove", { event: dynamic ->
        if (dragPointerId != num(event.pointerId)) return@addEventListener
        val deltaX = num(event.clientX) - dragStartX
        if (!dragMoved && kotlin.math.abs(deltaX) < 6) return@addEventListener
        dragMoved = true
        pager.asDynamic().classList.add("is-dragging")
        pager.asDynamic().scrollLeft = dragStartScroll - deltaX
        event.preventDefault()
    })
    val finishMouseDrag = { event: dynamic ->
        if (dragPointerId == num(event.pointerId)) {
            dragPointerId = null
            pager.asDynamic().classList.remove("is-dragging")
            if (dragMoved) {
                val width = num(pager.asDynamic().clientWidth)
                val rooms = JsSharedHolder.client.rooms.state.value.rooms
                if (width > 0 && rooms.isNotEmpty()) {
                    val targetPage = (num(pager.asDynamic().scrollLeft) / width + 0.5).toInt().coerceIn(0, rooms.lastIndex)
                    pager.asDynamic().scrollTo(targetPage * width, 0)
                }
            }
            dragMoved = false
        }
    }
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
    person.appendChild(el("span", "room-person-name", member.name))
    return person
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
            val row = el("article", "my-room-row")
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
            val remove = el("button", "tiny danger", text = Town.t("delete"))
            remove.setAttribute("type", "button")
            if (room.id in state.deletingRoomIds) remove.setAttribute("disabled", "disabled")
            remove.asDynamic().addEventListener("click", { event: dynamic -> event.stopPropagation() })
            remove.onClick {
                confirmDialog(shell, Town.t("deleteRoomAsk"), Town.t("deleteRoomHint"), Town.t("delete")) {
                    launchAction(JsSharedHolder.scope) {
                        if (!JsSharedHolder.client.rooms.deleteMyRoom(room.id)) {
                            toast(shell, JsSharedHolder.client.rooms.state.value.error ?: Town.t("unavailable"))
                        }
                    }
                }
            }
            row.appendChild(open)
            row.appendChild(remove)
            list.appendChild(row)
        }
    }

    val stopObserve = observeState(JsSharedHolder.scope, JsSharedHolder.client.rooms.state, ::paint)
    roomsUiCleanups += stopObserve
    launchAction(JsSharedHolder.scope) { JsSharedHolder.client.rooms.loadMine() }
    return shell
}
