package quest.saigon.web

import quest.saigon.Limits
import web.html.HTMLElement
import web.window.window

internal fun homeScreen(router: HistoryRouter): HTMLElement {
    val shell = el("section", "shell home-shell")
    val top = el("div", "topbar home-top")
    val brand = el("div", "feed-brand")
    val appIcon = el("img", "home-app-icon")
    appIcon.setAttribute("src", "/icon-192.png")
    appIcon.setAttribute("alt", Town.t("appName"))
    brand.appendChild(appIcon)
    brand.appendChild(el("div", "feed-app-name", text = Town.t("appName")))
    brand.appendChild(el("div", "home-subtitle", text = Town.t("homeSubtitle")))
    top.appendChild(brand)
    val actions = el("div", "top-actions")
    if (Town.me != null) {
        actions.appendChild(messagesButton(router))
        actions.appendChild(notificationButton(router, shell))
        actions.appendChild(plansButton(shell, router))
    }
    actions.appendChild(discoverButton(router))
    actions.appendChild(viewerButton(router, toComposer = false))
    top.appendChild(actions)
    shell.appendChild(top)

    val body = el("div", "home-body")
    shell.appendChild(body)

    val storiesSection = el("div", "home-stories")
    body.appendChild(storiesSection)
    storiesSection.appendChild(el("h2", "home-section-title", text = Town.t("stories")))
    val storiesRow = el("div", "home-stories-row")
    storiesSection.appendChild(storiesRow)
    val addStory = el("button", "location-post home-add-story")
    addStory.setAttribute("type", "button")
    addStory.appendChild(el("span", "add-story-plus", text = "+"))
    addStory.appendChild(el("span", "add-story-label", text = Town.t("addStory")))
    addStory.onClick { soundTap(); go(router, "/new") }
    storiesRow.appendChild(addStory)
    val seeAll = el("button", "location-post home-see-all")
    seeAll.setAttribute("type", "button")
    seeAll.appendChild(el("span", "see-all-label", text = Town.t("seeAll")))
    seeAll.onClick { soundTap(); go(router, "/feed") }
    storiesRow.appendChild(seeAll)

    val chipsRow = el("div", "home-chips")
    val thingsList = el("div", "home-things")
    val feed = HomeFeed(shell, router, chipsRow, thingsList)
    val startCard = startThingInput(shell, { feed.topics }, feed::reloadTopics, feed::reloadThings, feed::selectTopic)
    body.appendChild(el("h2", "home-section-title", text = Town.t("interestsHeader")))
    body.appendChild(startCard)
    body.appendChild(chipsRow)
    body.appendChild(thingsList)

    feed.renderChips()
    feed.reloadTopics()
    feed.reloadThings()
    attachPeekPanel(shell, router)
    PlansBadge.refresh()

    http("GET", "/api/posts?limit=${Limits.STORIES_LIMIT}") { status, text ->
        if (status != 200 || !shell.asDynamic().isConnected) return@http
        val posts = readLocationPosts(parseJson(text).posts)
        posts.forEach { post -> storiesRow.insertBefore(locationPostTile(post, router, showMessage = true), seeAll) }
        val gridPosts = posts.takeLast(4)
        if (gridPosts.isNotEmpty()) {
            val grid = el("div", "see-all-grid")
            grid.setAttribute("aria-hidden", "true")
            gridPosts.forEach { post ->
                val cell = el("div", "see-all-cell")
                val photo = post.photoUrl
                if (!photo.isNullOrBlank()) cell.asDynamic().style.backgroundImage = "url(\"$photo\")"
                grid.appendChild(cell)
            }
            seeAll.insertBefore(grid, seeAll.firstChild)
        }
    }

    return shell
}

private fun discoverButton(router: HistoryRouter): HTMLElement {
    val button = el("button", "notify-btn")
    button.setAttribute("type", "button")
    button.setAttribute("aria-label", Town.t("discover"))
    button.asDynamic().innerHTML = "<svg viewBox=\"0 0 24 24\"><path fill=\"currentColor\" d=\"M12 10.9c-.61 0-1.1.49-1.1 1.1s.49 1.1 1.1 1.1c.61 0 1.1-.49 1.1-1.1s-.49-1.1-1.1-1.1zM12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm2.19 12.19L6 18l3.81-8.19L18 6l-3.81 8.19z\"/></svg>"
    button.onClick { soundTap(); go(router, "/discover") }
    return button
}

private fun plansButton(host: HTMLElement, router: HistoryRouter): HTMLElement {
    val button = el("button", "notify-btn plans-btn")
    button.setAttribute("type", "button")
    button.setAttribute("aria-label", Town.t("activePlans"))
    button.asDynamic().innerHTML = "<svg viewBox=\"0 0 24 24\"><path fill=\"currentColor\" d=\"M16.48,10.41c-0.39,0.39-1.04,0.39-1.43,0l-4.47-4.46l-7.05,7.04l-0.66-0.63c-1.17-1.17-1.17-3.07,0-4.24l4.24-4.24c1.17-1.17,3.07-1.17,4.24,0L16.48,9C16.87,9.39,16.87,10.02,16.48,10.41z M17.18,8.29c0.78,0.78,0.78,2.05,0,2.83c-1.27,1.27-2.61,0.22-2.83,0l-3.76-3.76l-5.57,5.57c-0.39,0.39-0.39,1.02,0,1.41c0.39,0.39,1.02,0.39,1.42,0l4.62-4.62l0.71,0.71l-4.62,4.62c-0.39,0.39-0.39,1.02,0,1.41c0.39,0.39,1.02,0.39,1.42,0l4.62-4.62l0.71,0.71l-4.62,4.62c-0.39,0.39-0.39,1.02,0,1.41c0.39,0.39,1.02,0.39,1.41,0l4.62-4.62l0.71,0.71l-4.62,4.62c-0.39,0.39-0.39,1.02,0,1.41c0.39,0.39,1.02,0.39,1.41,0l8.32-8.34c1.17-1.17,1.17-3.07,0-4.24l-4.24-4.24c-1.15-1.15-3.01-1.17-4.18-0.06L17.18,8.29z\"/></svg>"
    val dot = el("span", "plans-dot")
    dot.setAttribute("aria-hidden", "true")
    dot.asDynamic().hidden = PlansBadge.pending <= 0
    button.appendChild(dot)
    button.onClick { soundTap(); openPlansPeek(host, router) }
    return button
}

private class HomeFeed(
    private val shell: HTMLElement,
    private val router: HistoryRouter,
    private val chipsRow: HTMLElement,
    private val thingsList: HTMLElement,
) {
    var popular = true
    val selectedTopics = mutableSetOf<String>().apply { addAll(Town.me?.selectedTopics.orEmpty()) }
    var topics: List<dynamic> = emptyList()
    private var topicsExpanded = false
    private var cursor: String? = null
    private var loadingThings = false
    private var thingsGeneration = 0
    private var prefsTimer: dynamic = null

    private fun thingUrl(): String {
        val topicQuery = if (selectedTopics.isEmpty()) "" else "&topics=${encodeQuery(selectedTopics.joinToString(","))}"
        val cursorQuery = if (cursor.isNullOrBlank()) "" else "&cursor=${encodeQuery(cursor!!)}"
        return "/api/things?limit=${Limits.THING_PAGE_SIZE}&popular=$popular$topicQuery$cursorQuery"
    }

    private fun appendThings(items: dynamic, next: dynamic) {
        val length = items.length as Int
        for (i in 0 until length) {
            thingsList.appendChild(thingCard(shell, router, items[i]))
        }
        cursor = (next as? String)?.takeIf { it.isNotBlank() }
        if (cursor != null) {
            val more = el("div", "home-more")
            more.appendChild(el("span", "spinner"))
            thingsList.appendChild(more)
            loadMore()
        }
    }

    private fun loadMore() {
        if (loadingThings || cursor == null) return
        loadingThings = true
        val generation = thingsGeneration
        http("GET", thingUrl()) { status, text ->
            loadingThings = false
            if (generation != thingsGeneration || !shell.asDynamic().isConnected) return@http
            thingsList.asDynamic().querySelector(".home-more")?.remove()
            if (status != 200) return@http
            val parsed = parseJson(text)
            appendThings(parsed.things, parsed.nextCursor)
        }
    }

    fun reloadThings() {
        val generation = ++thingsGeneration
        cursor = null
        thingsList.clear()
        loadingThings = true
        thingsList.appendChild(el("div", "home-loading") { it.appendChild(el("span", "spinner")) })
        http("GET", thingUrl()) { status, text ->
            loadingThings = false
            if (generation != thingsGeneration || !shell.asDynamic().isConnected) return@http
            thingsList.clear()
            if (status != 200) {
                thingsList.appendChild(el("p", "hint", text = errorText(text, status)))
                return@http
            }
            val parsed = parseJson(text)
            val items = parsed.things
            if ((items.length as Int) == 0) {
                thingsList.appendChild(el("p", "home-empty", text = Town.t("thingsEmpty")))
                return@http
            }
            appendThings(items, parsed.nextCursor)
        }
    }

    fun renderChips() {
        chipsRow.clear()
        chipsRow.appendChild(chip(Town.t("popular"), popular) {
            popular = !popular
            renderChips()
            reloadThings()
        })
        val visible = if (topicsExpanded) topics else topics.take(Limits.TOPICS_PREVIEW_COUNT)
        visible.forEach { topic ->
            val id = topic.id as String
            val label = if (id == Limits.OTHER_TOPIC_ID) Town.t("other") else localizedTranslation(topic.translations, "name", topic.name as String)
            val count = num(topic.thingCount).toInt()
            chipsRow.appendChild(chip(label, id in selectedTopics, count) {
                if (id in selectedTopics) selectedTopics.remove(id) else selectedTopics.add(id)
                renderChips()
                reloadThings()
                saveTopics()
            })
        }
        if (topics.size > Limits.TOPICS_PREVIEW_COUNT) {
            chipsRow.appendChild(chip(if (topicsExpanded) Town.t("seeLess") else Town.t("seeMore"), false) {
                topicsExpanded = !topicsExpanded
                renderChips()
            })
        }
    }

    fun reloadTopics() {
        http("GET", "/api/topics?limit=30") { status, text ->
            if (status != 200 || !shell.asDynamic().isConnected) return@http
            val arr = parseJson(text).topics
            val list = mutableListOf<dynamic>()
            val length = arr.length as Int
            for (i in 0 until length) list.add(arr[i])
            topics = list
            val validIds = list.map { it.id as String }.toSet()
            if (selectedTopics.removeAll { it !in validIds }) {
                reloadThings()
                saveTopics()
            }
            renderChips()
        }
    }

    fun selectTopic(id: String) {
        if (selectedTopics.add(id)) {
            renderChips()
            reloadThings()
            saveTopics()
        }
    }

    private fun saveTopics() {
        val me = Town.me ?: return
        Town.me = me.copy(selectedTopics = selectedTopics.toList())
        if (prefsTimer != null) window.asDynamic().clearTimeout(prefsTimer)
        prefsTimer = window.asDynamic().setTimeout({
            prefsTimer = null
            val payload = js("({})")
            payload.selectedTopics = selectedTopics.toTypedArray()
            http("PATCH", "/api/me", json = jsonStringify(payload)) { _, _ -> }
        }, 600)
    }
}

private fun chip(label: String, selected: Boolean, count: Int = 0, onClick: () -> Unit): HTMLElement {
    val button = el("button", if (selected) "pill-chip selected" else "pill-chip")
    button.setAttribute("type", "button")
    button.appendChild(el("span", text = label))
    if (count > 0) button.appendChild(el("span", "pill-chip-count", text = count.toString()))
    button.onClick { onClick() }
    return button
}

private fun startThingInput(
    shell: HTMLElement,
    topics: () -> List<dynamic>,
    reloadTopics: () -> Unit,
    reloadThings: () -> Unit,
    selectTopic: (String) -> Unit,
): HTMLElement {
    val card = el("div", "home-card start-card")
    val inputRow = el("div", "start-row")
    val me = Town.me
    if (me != null) {
        val face = personFace(me.photoUrl?.let(::prefixServerOrigin), me.name)
        face.asDynamic().classList.add("start-face")
        inputRow.appendChild(face)
    }
    val input = el("textarea", "start-input")
    input.setAttribute("placeholder", Town.t("whatToDo"))
    input.setAttribute("rows", "1")
    input.setAttribute("maxlength", Limits.THING_TEXT_MAX.toString())
    inputRow.appendChild(input)
    card.appendChild(inputRow)

    val options = el("div", "start-options")
    options.asDynamic().hidden = true
    card.appendChild(options)

    var selectedTopicId: String? = null
    var newTopicMode = false
    var pendingPhoto: dynamic = null

    options.appendChild(el("div", "start-topic-label", text = Town.t("pickTopic")))
    val topicChips = el("div", "home-chips start-topic-chips")
    options.appendChild(topicChips)
    val newTopicInput = el("input", "start-new-topic")
    newTopicInput.setAttribute("type", "text")
    newTopicInput.setAttribute("placeholder", Town.t("newTopic"))
    newTopicInput.setAttribute("maxlength", Limits.TOPIC_NAME_MAX.toString())
    newTopicInput.asDynamic().hidden = true
    options.appendChild(newTopicInput)

    val actionRow = el("div", "start-actions")
    val photoWrap = el("div", "start-photo")
    val addPhoto = el("button", "home-pill secondary", text = Town.t("addPhoto"))
    addPhoto.setAttribute("type", "button")
    val picker = el("input")
    picker.setAttribute("type", "file")
    picker.setAttribute("accept", "image/*")
    picker.asDynamic().hidden = true
    actionRow.appendChild(photoWrap)
    val addBtn = el("button", "home-pill primary start-add", text = Town.t("addThisActivity"))
    addBtn.setAttribute("type", "button")
    actionRow.appendChild(addBtn)
    options.appendChild(actionRow)

    fun renderTopicChips() {
        topicChips.clear()
        topics().forEach { topic ->
            val id = topic.id as String
            if (id == Limits.OTHER_TOPIC_ID) return@forEach
            topicChips.appendChild(chip(localizedTranslation(topic.translations, "name", topic.name as String), !newTopicMode && selectedTopicId == id) {
                newTopicMode = false
                newTopicInput.asDynamic().hidden = true
                selectedTopicId = if (selectedTopicId == id) null else id
                renderTopicChips()
            })
        }
        topicChips.appendChild(chip(Town.t("newTopic"), newTopicMode) {
            newTopicMode = !newTopicMode
            if (newTopicMode) selectedTopicId = null
            newTopicInput.asDynamic().hidden = !newTopicMode
            renderTopicChips()
        })
    }

    fun renderPhoto() {
        photoWrap.clear()
        val blob = pendingPhoto
        if (blob != null) {
            val thumb = el("div", "start-photo-thumb")
            val img = el("img")
            img.setAttribute("src", window.asDynamic().URL.createObjectURL(blob) as String)
            img.setAttribute("alt", "")
            thumb.appendChild(img)
            val remove = el("button", "start-photo-remove", text = "×")
            remove.setAttribute("type", "button")
            remove.setAttribute("aria-label", Town.t("removePhoto"))
            remove.onClick { pendingPhoto = null; renderPhoto() }
            thumb.appendChild(remove)
            photoWrap.appendChild(thumb)
        } else {
            photoWrap.appendChild(addPhoto)
        }
        photoWrap.appendChild(picker)
    }

    addPhoto.onClick { picker.asDynamic().click() }
    picker.asDynamic().onchange = change@{
        val file = picker.asDynamic().files[0] ?: return@change
        preparePhoto(file, false, { blob ->
            pendingPhoto = blob
            renderPhoto()
        }, {
            toast(shell, Town.t("invalidPhoto"))
        })
        picker.asDynamic().value = ""
    }

    fun autoGrow() {
        input.asDynamic().style.height = "auto"
        input.asDynamic().style.height = "${input.asDynamic().scrollHeight}px"
    }

    fun reveal() {
        val revealed = (input.asDynamic().value as String).trim().length >= Limits.THING_MIN_CHARS
        options.asDynamic().hidden = !revealed
        if (revealed) renderTopicChips()
    }
    input.asDynamic().addEventListener("input", { autoGrow(); reveal() })

    fun submit() {
        if (Town.me == null) {
            showAuthDialog(shell, onSuccess = { submit() })
            return
        }
        val trimmed = (input.asDynamic().value as String).trim()
        if (trimmed.length < Limits.THING_MIN_CHARS) return
        val payload = js("({})")
        payload.text = trimmed
        val topicId = selectedTopicId
        var usedNewTopicName = false
        if (topicId != null) {
            payload.topicId = topicId
        } else {
            val name = (newTopicInput.asDynamic().value as String).trim()
            if (name.isNotBlank()) {
                payload.topicName = name
                usedNewTopicName = true
            }
        }
        addBtn.asDynamic().disabled = true
        http("POST", "/api/things", json = jsonStringify(payload)) { status, text ->
            addBtn.asDynamic().disabled = false
            if (!shell.asDynamic().isConnected) return@http
            if (status != 201 && status != 200) {
                toast(shell, errorText(text, status))
                return@http
            }
            soundSend()
            val created = parseJson(text)
            val blob = pendingPhoto
            if (blob != null) {
                val form = js("new FormData()")
                form.append("photo", blob, "thing.jpg")
                http("POST", "/api/things/${created.id}/photos", form = form) { _, _ -> }
            }
            input.asDynamic().value = ""
            autoGrow()
            newTopicInput.asDynamic().value = ""
            selectedTopicId = null
            newTopicMode = false
            pendingPhoto = null
            options.asDynamic().hidden = true
            renderPhoto()
            val newTopicId = if (usedNewTopicName) (created.topicId as? String)?.takeIf { it.isNotBlank() } else null
            reloadTopics()
            if (newTopicId != null) selectTopic(newTopicId) else reloadThings()
        }
    }
    addBtn.onClick { submit() }

    renderPhoto()
    return card
}

private fun thingCard(
    shell: HTMLElement,
    router: HistoryRouter,
    thing: dynamic,
): HTMLElement {
    val card = el("div", "home-card thing-card")
    val id = thing.id as String

    fun replace(updated: dynamic) {
        if (!card.asDynamic().isConnected) return
        card.replaceWith(thingCard(shell, router, updated))
    }

    fun reconcile() {
        http("GET", "/api/things/$id") { status, text ->
            if (status == 200 && shell.asDynamic().isConnected) replace(parseJson(text))
        }
    }

    card.onClick { openInterestedUsersSheet(shell, router, thing, ::reconcile) }
    val topicName = localizedTranslation(thing.translations, "topicName", (thing.topicName as? String).orEmpty()).ifBlank { Town.t("other") }
    card.appendChild(el("div", "thing-topic", text = topicName))
    card.appendChild(el("div", "thing-text", text = localizedTranslation(thing.translations, "text", (thing.text as? String).orEmpty())))
    val photoUrl = (thing.photoUrl as? String)?.let(::prefixServerOrigin)
    if (!photoUrl.isNullOrBlank()) {
        val photo = el("img", "thing-photo")
        photo.setAttribute("src", photoUrl)
        photo.setAttribute("alt", "")
        photo.setAttribute("loading", "lazy")
        card.appendChild(photo)
    }
    val foot = el("div", "thing-foot")
    val people = thing.interestedPeople
    val faces = el("div", "home-faces")
    val count = num(people.length).toInt()
    val show = minOf(count, Limits.WANT_CARD_MEMBER_LIMIT)
    for (i in 0 until show) {
        val person = people[i]
        faces.appendChild(personFace((person.photoUrl as? String)?.let(::prefixServerOrigin), (person.name as? String).orEmpty()))
    }
    if (show > 0) foot.appendChild(faces)
    val interestedCount = num(thing.interestedCount).toInt()
    if (interestedCount > 0) foot.appendChild(el("span", "thing-count", text = interestedCount.toString()))
    foot.appendChild(el("span", "thing-spacer"))
    val interested = thing.interested == true
    if (interested) {
        val cta = el("button", "home-pill secondary thing-cta", text = Town.t("seeInterested"))
        cta.setAttribute("type", "button")
        cta.asDynamic().addEventListener("click", { event: dynamic -> event.stopPropagation() })
        cta.onClick { openInterestedUsersSheet(shell, router, thing, ::reconcile) }
        foot.appendChild(cta)
    } else {
        val cta = el("button", "home-pill primary thing-cta", text = Town.t("countMeIn"))
        cta.setAttribute("type", "button")
        cta.asDynamic().addEventListener("click", { event: dynamic -> event.stopPropagation() })
        cta.onClick {
            if (Town.me == null) {
                showAuthDialog(shell, onSuccess = { reconcile() })
                return@onClick
            }
            cta.asDynamic().disabled = true
            val optimistic = parseJson(jsonStringify(thing))
            optimistic.interested = true
            optimistic.interestedCount = interestedCount + 1
            val me = Town.me
            if (me != null) {
                val self = js("({})")
                self.id = me.id
                self.name = me.name
                self.photoUrl = me.photoUrl
                self.location = me.location
                self.intro = me.intro
                val faces = js("[]")
                faces.push(self)
                val prevPeople = optimistic.interestedPeople
                if (prevPeople != null && prevPeople != undefined) {
                    val prevLength = num(prevPeople.length).toInt()
                    for (i in 0 until prevLength) {
                        val person = prevPeople[i]
                        if (person.id != me.id) faces.push(person)
                    }
                }
                optimistic.interestedPeople = faces
            }
            replace(optimistic)
            http("POST", "/api/things/$id/interest") { status, text ->
                if (!shell.asDynamic().isConnected) return@http
                if (status == 200) {
                    soundSuccess()
                    replace(parseJson(text))
                } else {
                    toast(shell, errorText(text, status))
                    reconcile()
                }
            }
        }
        foot.appendChild(cta)
    }
    card.appendChild(foot)
    return card
}

internal fun personFace(photoUrl: String?, name: String): HTMLElement {
    return if (!photoUrl.isNullOrBlank()) {
        el("img", "face") { it.setAttribute("src", photoUrl); it.setAttribute("alt", "") }
    } else {
        el("span", "face initial", text = name.take(1).uppercase())
    }
}
