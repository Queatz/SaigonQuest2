package quest.saigon.web

import quest.saigon.Limits
import web.html.HTMLElement

internal fun adminScreen(router: HistoryRouter): HTMLElement {
    if (!Town.meKnown) return el("section", "shell")
    val shell = el("section", "shell page-shell")
    shell.appendChild(pageHead(router, Town.t("admin"), showProfile = true))
    val body = el("div", "page-body")
    shell.appendChild(body)
    http("GET", "/api/admin/me") { status, _ ->
        if (shell.asDynamic().isConnected != true) return@http
        if (status != 200) {
            router.navigate("/", replace = true)
            return@http
        }
        Town.me = Town.me?.copy(admin = true)
        paintAdmin(body, shell, router)
    }
    return shell
}

private fun paintAdmin(body: HTMLElement, shell: HTMLElement, router: HistoryRouter) {
    val chips = el("div", "chip-row")
    val usersChip = el("button", "chip selected", text = Town.t("adminUsers"))
    usersChip.setAttribute("type", "button")
    val postsChip = el("button", "chip", text = Town.t("adminPosts"))
    postsChip.setAttribute("type", "button")
    val commentsChip = el("button", "chip", text = Town.t("adminComments"))
    commentsChip.setAttribute("type", "button")
    val wantsChip = el("button", "chip", text = Town.t("adminWants"))
    wantsChip.setAttribute("type", "button")
    val doingNowsChip = el("button", "chip", text = Town.t("adminDoingNows"))
    doingNowsChip.setAttribute("type", "button")
    val roomsChip = el("button", "chip", text = Town.t("adminRooms"))
    roomsChip.setAttribute("type", "button")
    val thingsChip = el("button", "chip", text = Town.t("adminThings"))
    thingsChip.setAttribute("type", "button")
    val topicsChip = el("button", "chip", text = Town.t("adminTopics"))
    topicsChip.setAttribute("type", "button")
    chips.appendChild(usersChip)
    chips.appendChild(postsChip)
    chips.appendChild(commentsChip)
    chips.appendChild(wantsChip)
    chips.appendChild(doingNowsChip)
    chips.appendChild(roomsChip)
    chips.appendChild(thingsChip)
    chips.appendChild(topicsChip)
    val pane = el("div", "admin-pane")
    body.appendChild(chips)
    body.appendChild(pane)

    fun select(tab: String) {
        usersChip.asDynamic().classList.toggle("selected", tab == "users")
        postsChip.asDynamic().classList.toggle("selected", tab == "posts")
        commentsChip.asDynamic().classList.toggle("selected", tab == "comments")
        wantsChip.asDynamic().classList.toggle("selected", tab == "wants")
        doingNowsChip.asDynamic().classList.toggle("selected", tab == "doing-nows")
        roomsChip.asDynamic().classList.toggle("selected", tab == "rooms")
        thingsChip.asDynamic().classList.toggle("selected", tab == "things")
        topicsChip.asDynamic().classList.toggle("selected", tab == "topics")
        pane.clear()
        when (tab) {
            "users" -> {
                val list = el("div", "admin-users")
                pane.appendChild(list)
                loadAdminUsers(list, shell, null)
            }
            "posts" -> {
                val list = el("div", "own-posts")
                pane.appendChild(list)
                loadAdminPosts(list, shell, router, null)
            }
            "wants" -> {
                val list = el("div", "admin-wants")
                pane.appendChild(list)
                loadAdminWants(list, shell, null)
            }
            "doing-nows" -> {
                val list = el("div", "admin-doing-nows")
                pane.appendChild(list)
                loadAdminDoingNows(list, shell, null)
            }
            "rooms" -> {
                val list = el("div", "admin-rooms")
                pane.appendChild(list)
                loadAdminRooms(list, shell, null)
            }
            "things" -> {
                val list = el("div", "admin-things")
                pane.appendChild(list)
                loadAdminThings(list, shell, null)
            }
            "topics" -> {
                val list = el("div", "admin-topics")
                pane.appendChild(list)
                loadAdminTopics(list, shell)
            }
            else -> {
                val list = el("div", "admin-comments")
                pane.appendChild(list)
                loadAdminComments(list, shell, null)
            }
        }
    }

    usersChip.onClick { select("users") }
    postsChip.onClick { select("posts") }
    commentsChip.onClick { select("comments") }
    wantsChip.onClick { select("wants") }
    doingNowsChip.onClick { select("doing-nows") }
    roomsChip.onClick { select("rooms") }
    thingsChip.onClick { select("things") }
    topicsChip.onClick { select("topics") }
    select("users")
}

private fun loadAdminUsers(list: HTMLElement, shell: HTMLElement, cursor: String?) {
    val query = if (cursor.isNullOrBlank()) {
        "/api/admin/users?limit=20"
    } else {
        "/api/admin/users?limit=20&cursor=${encodeQuery(cursor)}"
    }
    http("GET", query) { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val parsed = parseJson(text)
        val users = parsed.users
        val length = nodeCount(users)
        if (length == 0 && list.childNodes.length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("noUsers")))
            return@http
        }
        for (i in 0 until length) list.appendChild(adminUserRow(users[i], shell))
        val next = parsed.nextCursor as? String
        if (!next.isNullOrBlank()) {
            list.appendChild(el("button", "text-button", text = Town.t("loadMore")) { button ->
                button.setAttribute("type", "button")
                button.onClick {
                    button.asDynamic().remove()
                    loadAdminUsers(list, shell, next)
                }
            })
        }
    }
}

private fun adminUserRow(user: dynamic, shell: HTMLElement): HTMLElement {
    val row = el("article", "admin-user")
    val name = (user.name as? String).orEmpty()
    val photoUrl = user.photoUrl as? String
    row.appendChild(publicFace(name, photoUrl))
    val copy = el("div", "admin-user-copy")
    val title = el("div", "admin-user-title")
    title.appendChild(el("strong", text = name))
    val badge = el("span", "admin-paused", text = Town.t("paused"))
    badge.asDynamic().hidden = user.paused != true
    title.appendChild(badge)
    copy.appendChild(title)
    val intro = (user.intro as? String).orEmpty()
    if (intro.isNotBlank()) copy.appendChild(el("p", "admin-user-bio", text = intro))
    copy.appendChild(
        el("p", "admin-user-count", text = Town.t("postCount", mapOf("count" to num(user.postCount).toLong().toString()))),
    )
    row.appendChild(copy)
    val id = user.id as String
    val action = el("button", if (user.paused == true) "tiny" else "tiny danger", text = Town.t(if (user.paused == true) "unpauseUser" else "pauseUser"))
    action.setAttribute("type", "button")
    action.onClick {
        val paused = action.asDynamic().classList.contains("danger") != true
        val path = if (paused) "/api/admin/users/$id/unpause" else "/api/admin/users/$id/pause"
        action.setAttribute("disabled", "disabled")
        http("POST", path) { status, body ->
            action.removeAttribute("disabled")
            if (status != 200) {
                toast(shell, errorText(body, status))
                return@http
            }
            val nextPaused = parseJson(body).paused == true
            badge.asDynamic().hidden = !nextPaused
            action.textContent = Town.t(if (nextPaused) "unpauseUser" else "pauseUser")
            action.asDynamic().classList.toggle("danger", !nextPaused)
        }
    }
    row.appendChild(action)
    return row
}

private fun loadAdminPosts(list: HTMLElement, shell: HTMLElement, router: HistoryRouter, cursor: String?) {
    val query = if (cursor.isNullOrBlank()) {
        "/api/admin/posts?limit=20"
    } else {
        "/api/admin/posts?limit=20&cursor=${encodeQuery(cursor)}"
    }
    http("GET", query) { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val parsed = parseJson(text)
        val posts = parsed.posts
        val length = nodeCount(posts)
        if (length == 0 && list.childNodes.length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("noPosts")))
            return@http
        }
        for (i in 0 until length) list.appendChild(adminPostRow(posts[i], shell, router))
        val next = parsed.nextCursor as? String
        if (!next.isNullOrBlank()) {
            list.appendChild(el("button", "text-button", text = Town.t("loadMore")) { button ->
                button.setAttribute("type", "button")
                button.onClick {
                    button.asDynamic().remove()
                    loadAdminPosts(list, shell, router, next)
                }
            })
        }
    }
}

private fun adminPostRow(post: dynamic, shell: HTMLElement, router: HistoryRouter): HTMLElement {
    val row = el("article", "own-post")
    val photo = el("img", "own-post-photo")
    photo.setAttribute("src", prefixServerOrigin(post.photoUrl as? String ?: ""))
    photo.setAttribute("alt", "")
    row.appendChild(photo)
    val copy = el("div", "own-post-copy")
    val author = el("div", "admin-post-author")
    val authorName = (post.authorName as? String).orEmpty()
    author.appendChild(publicFace(authorName, post.authorPhotoUrl as? String))
    author.appendChild(el("strong", text = authorName))
    copy.appendChild(author)
    copy.appendChild(el("p", "own-post-message", text = post.message as? String ?: ""))
    val musicName = post.musicName as? String
    if (!musicName.isNullOrBlank()) {
        copy.appendChild(el("p", "own-post-music", text = "🎵 $musicName"))
    }
    val stats = el("p", "post-stats")
    stats.appendChild(stat(num(post.views).toLong().toString(), Town.t("views")))
    stats.appendChild(stat(num(post.replyClicks).toLong().toString(), Town.t("repliesClicked")))
    stats.appendChild(stat(num(post.shareClicks).toLong().toString(), Town.t("shareClicked")))
    copy.appendChild(stats)
    copy.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            confirmDialog(shell, Town.t("deletePostAsk"), Town.t("deletePostHint")) {
                val id = post.id as String
                http("DELETE", "/api/admin/posts/$id") { code, body ->
                    if (code == 200) {
                        row.asDynamic().remove()
                        if (shell.asDynamic().querySelector(".own-post") == null) refresh(router)
                    } else {
                        toast(shell, errorText(body, code))
                    }
                }
            }
        }
    })
    row.appendChild(copy)
    return row
}

private fun loadAdminComments(list: HTMLElement, shell: HTMLElement, cursor: String?) {
    val query = if (cursor.isNullOrBlank()) {
        "/api/admin/comments?limit=50"
    } else {
        "/api/admin/comments?limit=50&cursor=${encodeQuery(cursor)}"
    }
    http("GET", query) { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val parsed = parseJson(text)
        val comments = parsed.comments
        val length = nodeCount(comments)
        if (length == 0 && list.childNodes.length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("noComments")))
            return@http
        }
        for (i in 0 until length) list.appendChild(adminCommentRow(comments[i], shell))
        val next = parsed.nextCursor as? String
        if (!next.isNullOrBlank()) {
            list.appendChild(el("button", "text-button", text = Town.t("loadMore")) { button ->
                button.setAttribute("type", "button")
                button.onClick {
                    button.asDynamic().remove()
                    loadAdminComments(list, shell, next)
                }
            })
        }
    }
}

private fun adminCommentRow(comment: dynamic, shell: HTMLElement): HTMLElement {
    val card = commentFrom(comment)
    val row = el("article", "admin-comment")
    row.appendChild(publicFace(card.authorName, card.authorPhotoUrl))
    val copy = el("div", "admin-user-copy")
    val title = el("div", "admin-user-title")
    title.appendChild(el("strong", text = card.authorName))
    title.appendChild(el("span", "comment-time", text = relativeTime(card.createdAt)))
    copy.appendChild(title)
    if (!card.replyToText.isNullOrBlank()) {
        val quote = el("div", "comment-quote")
        appendLinkedText(quote, "@${card.replyToAuthorName}: ${card.replyToText}")
        copy.appendChild(quote)
    }
    copy.appendChild(linkedParagraph(card.text, "admin-comment-text"))
    if (!card.postText.isNullOrBlank()) {
        val preview = el("div", "admin-comment-post")
        preview.appendChild(el("strong", text = Town.t("onPost")))
        preview.appendChild(el("span", text = card.postText))
        copy.appendChild(preview)
    }
    row.appendChild(copy)
    row.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            confirmDialog(shell, Town.t("deleteCommentAsk"), Town.t("deleteCommentHint")) {
                http("DELETE", "/api/admin/comments/${card.id}") { code, body ->
                    if (code == 200) row.asDynamic().remove()
                    else toast(shell, errorText(body, code))
                }
            }
        }
    })
    return row
}

private fun loadAdminWants(list: HTMLElement, shell: HTMLElement, cursor: String?) {
    val query = if (cursor.isNullOrBlank()) {
        "/api/admin/wants?limit=50"
    } else {
        "/api/admin/wants?limit=50&cursor=${encodeQuery(cursor)}"
    }
    http("GET", query) { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val parsed = parseJson(text)
        val wants = parsed.wants
        val length = nodeCount(wants)
        if (length == 0 && list.childNodes.length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("noWants")))
            return@http
        }
        for (i in 0 until length) list.appendChild(adminWantRow(wants[i], shell))
        val next = parsed.nextCursor as? String
        if (!next.isNullOrBlank()) {
            list.appendChild(el("button", "text-button", text = Town.t("loadMore")) { button ->
                button.setAttribute("type", "button")
                button.onClick {
                    button.asDynamic().remove()
                    loadAdminWants(list, shell, next)
                }
            })
        }
    }
}

private fun adminWantRow(wantNode: dynamic, shell: HTMLElement): HTMLElement {
    val want = parseWantCardData(wantNode)
    val row = el("article", "admin-want")
    val main = el("div", "admin-want-main")
    if (!want.photoUrl.isNullOrBlank()) {
        main.appendChild(el("img", "admin-want-thumb") { img ->
            img.setAttribute("src", prefixServerOrigin(want.photoUrl))
            img.setAttribute("alt", "")
        })
    }
    val copy = el("div", "admin-user-copy")
    val title = el("div", "admin-user-title")
    title.appendChild(el("strong", text = want.name))
    copy.appendChild(title)
    copy.appendChild(
        el("p", "admin-user-count", text = Town.t("wantMembersCount", mapOf("count" to want.memberCount.toString()))),
    )
    main.appendChild(copy)
    row.appendChild(main)
    row.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            confirmDialog(shell, Town.t("deleteWantAsk"), Town.t("deleteWantHint")) {
                http("DELETE", "/api/admin/wants/${encodeQuery(want.id)}") { code, body ->
                    if (code == 200) row.asDynamic().remove()
                    else toast(shell, errorText(body, code))
                }
            }
        }
    })
    return row
}

private fun loadAdminDoingNows(list: HTMLElement, shell: HTMLElement, cursor: String?) {
    val query = if (cursor.isNullOrBlank()) {
        "/api/admin/doing-nows?limit=50"
    } else {
        "/api/admin/doing-nows?limit=50&cursor=${encodeQuery(cursor)}"
    }
    http("GET", query) { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val parsed = parseJson(text)
        val doingNows = parsed.doingNows
        val length = nodeCount(doingNows)
        if (length == 0 && list.childNodes.length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("noDoingNows")))
            return@http
        }
        for (index in 0 until length) list.appendChild(adminDoingNowRow(doingNows[index], shell))
        val next = parsed.nextCursor as? String
        if (!next.isNullOrBlank()) {
            list.appendChild(el("button", "text-button", text = Town.t("loadMore")) { button ->
                button.setAttribute("type", "button")
                button.onClick {
                    button.asDynamic().remove()
                    loadAdminDoingNows(list, shell, next)
                }
            })
        }
    }
}

private fun adminDoingNowRow(doingNow: dynamic, shell: HTMLElement): HTMLElement {
    val id = (doingNow.id as? String).orEmpty()
    val row = el("article", "admin-doing-now")
    val main = el("div", "admin-doing-now-main")
    val copy = el("div", "admin-user-copy")
    val title = el("div", "admin-user-title")
    title.appendChild(el("strong", text = doingNow.name as? String ?: ""))
    copy.appendChild(title)
    copy.appendChild(
        el("p", "admin-user-count", text = Town.t("wantMembersCount", mapOf("count" to num(doingNow.memberCount).toLong().toString()))),
    )
    main.appendChild(copy)
    row.appendChild(main)
    row.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            confirmDialog(shell, Town.t("deleteDoingNowAsk"), Town.t("deleteDoingNowHint")) {
                http("DELETE", "/api/admin/doing-nows/${encodeQuery(id)}") { code, body ->
                    if (code == 200) row.asDynamic().remove()
                    else toast(shell, errorText(body, code))
                }
            }
        }
    })
    return row
}

private fun loadAdminRooms(list: HTMLElement, shell: HTMLElement, cursor: String?) {
    val query = if (cursor.isNullOrBlank()) {
        "/api/admin/rooms?limit=20"
    } else {
        "/api/admin/rooms?limit=20&cursor=${encodeQuery(cursor)}"
    }
    http("GET", query) { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val parsed = parseJson(text)
        val rooms = parsed.rooms
        val length = nodeCount(rooms)
        if (length == 0 && list.childNodes.length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("noRooms")))
            return@http
        }
        for (i in 0 until length) list.appendChild(adminRoomRow(rooms[i], shell))
        val next = parsed.nextCursor as? String
        if (!next.isNullOrBlank()) {
            list.appendChild(el("button", "text-button", text = Town.t("loadMore")) { button ->
                button.setAttribute("type", "button")
                button.onClick {
                    button.asDynamic().remove()
                    loadAdminRooms(list, shell, next)
                }
            })
        }
    }
}

private fun adminRoomRow(roomNode: dynamic, shell: HTMLElement): HTMLElement {
    val id = (roomNode.id as? String).orEmpty()
    val name = (roomNode.name as? String).orEmpty()
    val photoUrl = roomNode.photoUrl as? String
    val row = el("article", "admin-room")
    val main = el("div", "admin-room-main")
    if (!photoUrl.isNullOrBlank()) {
        main.appendChild(el("img", "admin-room-thumb") { img ->
            img.setAttribute("src", prefixServerOrigin(photoUrl))
            img.setAttribute("alt", "")
        })
    }
    val copy = el("div", "admin-user-copy")
    val title = el("div", "admin-user-title")
    title.appendChild(el("strong", text = name))
    copy.appendChild(title)
    copy.appendChild(
        el("p", "admin-user-count", text = Town.t("wantMembersCount", mapOf("count" to num(roomNode.memberCount).toLong().toString()))),
    )
    main.appendChild(copy)
    row.appendChild(main)
    row.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            confirmDialog(shell, Town.t("deleteRoomAsk"), Town.t("deleteRoomHint")) {
                http("DELETE", "/api/admin/rooms/${encodeQuery(id)}") { code, body ->
                    if (code == 200) row.asDynamic().remove()
                    else toast(shell, errorText(body, code))
                }
            }
        }
    })
    return row
}

private fun loadAdminThings(list: HTMLElement, shell: HTMLElement, cursor: String?) {
    val query = if (cursor.isNullOrBlank()) {
        "/api/admin/things?limit=20"
    } else {
        "/api/admin/things?limit=20&cursor=${encodeQuery(cursor)}"
    }
    http("GET", query) { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val parsed = parseJson(text)
        val things = parsed.things
        val length = nodeCount(things)
        if (length == 0 && list.childNodes.length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("thingsEmpty")))
            return@http
        }
        for (i in 0 until length) list.appendChild(adminThingRow(things[i], shell))
        val next = parsed.nextCursor as? String
        if (!next.isNullOrBlank()) {
            list.appendChild(el("button", "text-button", text = Town.t("loadMore")) { button ->
                button.setAttribute("type", "button")
                button.onClick {
                    button.asDynamic().remove()
                    loadAdminThings(list, shell, next)
                }
            })
        }
    }
}

private fun adminThingRow(thing: dynamic, shell: HTMLElement): HTMLElement {
    val id = (thing.id as? String).orEmpty()
    val row = el("article", "admin-thing")
    val main = el("div", "admin-thing-main")
    val photoUrl = thing.photoUrl as? String
    if (!photoUrl.isNullOrBlank()) {
        main.appendChild(el("img", "admin-thing-thumb") { img ->
            img.setAttribute("src", prefixServerOrigin(photoUrl))
            img.setAttribute("alt", "")
        })
    }
    val copy = el("div", "admin-user-copy")
    val title = el("div", "admin-user-title")
    title.appendChild(el("strong", text = thing.text as? String ?: ""))
    copy.appendChild(title)
    val authorName = (thing.authorName as? String).orEmpty()
    val meta = el("div", "admin-thing-meta")
    val face = publicFace(authorName, thing.authorPhotoUrl as? String)
    face.asDynamic().classList.add("tiny")
    meta.appendChild(face)
    meta.appendChild(el("span", text = authorName))
    val topicName = (thing.topicName as? String).orEmpty().ifBlank { Town.t("other") }
    meta.appendChild(el("span", "admin-thing-topic", text = topicName))
    copy.appendChild(meta)
    copy.appendChild(
        el("p", "admin-user-count", text = Town.t("interestedCount", mapOf("count" to num(thing.interestedCount).toLong().toString()))),
    )
    main.appendChild(copy)
    row.appendChild(main)
    val actions = el("div", "admin-thing-actions")
    actions.appendChild(el("button", "tiny", text = Town.t("edit")) { button ->
        button.setAttribute("type", "button")
        button.onClick { openAdminThingEditDialog(thing, shell, row) }
    })
    actions.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            confirmDialog(shell, Town.t("deleteThingAsk"), Town.t("deleteThingHint")) {
                http("DELETE", "/api/admin/things/${encodeQuery(id)}") { code, body ->
                    if (code == 200) row.asDynamic().remove()
                    else toast(shell, errorText(body, code))
                }
            }
        }
    })
    row.appendChild(actions)
    return row
}

private fun openAdminThingEditDialog(thing: dynamic, shell: HTMLElement, row: HTMLElement) {
    if (shell.asDynamic().querySelector(".admin-thing-edit-dialog") != null) return
    http("GET", "/api/admin/topics") { status, text ->
        if (status != 200) {
            toast(shell, errorText(text, status))
            return@http
        }
        if (shell.asDynamic().querySelector(".admin-thing-edit-dialog") != null) return@http
        val topics = parseJson(text).topics
        val id = (thing.id as? String).orEmpty()
        val originalText = (thing.text as? String).orEmpty()
        val originalTopicId = thing.topicId as? String
        var selectedTopicId = originalTopicId

        val backdrop = el("div", "dialog-backdrop admin-thing-edit-dialog")
        val dialog = el("section", "dialog")
        dialog.appendChild(el("h2", text = Town.t("editThing")))
        val field = el("textarea")
        field.setAttribute("placeholder", Town.t("whatToDo"))
        field.setAttribute("rows", "3")
        field.setAttribute("maxlength", Limits.THING_TEXT_MAX.toString())
        field.asDynamic().value = originalText
        dialog.appendChild(field)
        dialog.appendChild(el("p", "hint", text = Town.t("pickTopic")))
        val topicRow = el("div", "chip-row")
        val options = mutableListOf<Pair<String?, HTMLElement>>()
        options.add(null to el("button", "chip", text = Town.t("other")))
        for (i in 0 until nodeCount(topics)) {
            val topic = topics[i]
            options.add((topic.id as? String) to el("button", "chip", text = topic.name as? String ?: ""))
        }
        fun repaintChips() {
            options.forEach { (optionId, chip) ->
                chip.asDynamic().classList.toggle("selected", optionId == selectedTopicId)
            }
        }
        options.forEach { (optionId, chip) ->
            chip.setAttribute("type", "button")
            chip.onClick {
                selectedTopicId = optionId
                repaintChips()
            }
            topicRow.appendChild(chip)
        }
        repaintChips()
        dialog.appendChild(topicRow)
        val error = el("p", "form-error")
        error.asDynamic().hidden = true
        dialog.appendChild(error)
        val actions = el("div", "dialog-actions")
        val cancel = el("button", "secondary", text = Town.t("cancel"))
        cancel.setAttribute("type", "button")
        cancel.onClick { backdrop.asDynamic().remove() }
        val save = el("button", "primary", text = Town.t("save"))
        save.setAttribute("type", "button")
        save.onClick {
            val trimmed = (field.asDynamic().value as? String).orEmpty().trim()
            if (trimmed.length < Limits.THING_MIN_CHARS) {
                error.textContent = Town.t("invalidThingText")
                error.asDynamic().hidden = false
                return@onClick
            }
            val payload = js("({})")
            var changed = false
            if (trimmed != originalText) {
                payload.text = trimmed
                changed = true
            }
            if (selectedTopicId != originalTopicId) {
                payload.topicId = selectedTopicId ?: ""
                changed = true
            }
            if (!changed) {
                backdrop.asDynamic().remove()
                return@onClick
            }
            save.setAttribute("disabled", "disabled")
            http("PATCH", "/api/admin/things/${encodeQuery(id)}", json = jsonStringify(payload)) { code, body ->
                save.removeAttribute("disabled")
                if (code == 200) {
                    backdrop.asDynamic().remove()
                    row.asDynamic().replaceWith(adminThingRow(parseJson(body), shell))
                } else {
                    error.textContent = errorText(body, code)
                    error.asDynamic().hidden = false
                }
            }
        }
        actions.appendChild(cancel)
        actions.appendChild(save)
        dialog.appendChild(actions)
        backdrop.appendChild(dialog)
        shell.appendChild(backdrop)
        field.asDynamic().focus()
    }
}

private fun loadAdminTopics(list: HTMLElement, shell: HTMLElement) {
    http("GET", "/api/admin/topics") { status, text ->
        if (status != 200) {
            if (list.childNodes.length == 0) list.appendChild(el("p", "hint", text = Town.t("unavailable")))
            return@http
        }
        val topics = parseJson(text).topics
        val length = nodeCount(topics)
        if (length == 0) {
            list.appendChild(el("p", "hint", text = Town.t("topicsEmpty")))
            return@http
        }
        for (i in 0 until length) list.appendChild(adminTopicRow(topics[i], shell))
    }
}

private fun adminTopicRow(topic: dynamic, shell: HTMLElement): HTMLElement {
    val id = (topic.id as? String).orEmpty()
    val row = el("article", "admin-topic")
    val copy = el("div", "admin-user-copy")
    val title = el("div", "admin-user-title")
    title.appendChild(el("strong", text = topic.name as? String ?: ""))
    copy.appendChild(title)
    copy.appendChild(
        el("p", "admin-user-count", text = Town.t("topicThingCount", mapOf("count" to num(topic.thingCount).toLong().toString()))),
    )
    row.appendChild(copy)
    row.appendChild(el("button", "tiny danger", text = Town.t("delete")) { button ->
        button.setAttribute("type", "button")
        button.onClick {
            confirmDialog(shell, Town.t("deleteTopicAsk"), Town.t("deleteTopicHint")) {
                http("DELETE", "/api/admin/topics/${encodeQuery(id)}") { code, body ->
                    if (code == 200) row.asDynamic().remove()
                    else toast(shell, errorText(body, code))
                }
            }
        }
    })
    return row
}

private fun publicFace(name: String, photoUrl: String?): HTMLElement {
    return if (!photoUrl.isNullOrBlank()) {
        el("img", "face") { image ->
            image.setAttribute("src", prefixServerOrigin(photoUrl))
            image.setAttribute("alt", "")
        }
    } else {
        el("span", "face initial", text = name.take(1).uppercase().ifBlank { "?" })
    }
}

private fun stat(count: String, label: String): HTMLElement {
    val node = el("span", "stat")
    node.appendChild(el("b", text = count))
    node.asDynamic().append(" $label")
    return node
}

private fun nodeCount(nodes: dynamic): Int {
    if (nodes == null || nodes == undefined) return 0
    return nodes.length as Int
}
