package quest.saigon.web

import quest.saigon.Limits
import web.dom.document
import web.html.HTMLElement
import web.window.window

internal class DoingNowInput(
    private val host: HTMLElement,
) {
    val root = el("div", "doing-now-ui")
    private val entry = el("form", "doing-now-entry")
    private val inputWrap = el("div", "doing-now-input-wrap")
    private val input = el("input", "doing-now-input")
    private val hintEmoji = el("span", "doing-now-input-emoji")
    private val clearButton = el("button", "doing-now-input-clear")
    private val shareButton = el("button", "primary room-say-send doing-now-share")
    private val how = el("div", "doing-now-how", text = Town.t("doingNowHow"))
    private val overlay = el("div", "doing-now-overlay")
    private val chips = el("div", "doing-now-chips")
    private val empty = el("p", "doing-now-empty", text = Town.t("noDoingNows"))
    private val emojis = mutableListOf<String>()
    private val timers = mutableListOf<dynamic>()
    private var emojiIndex = 0
    private var emojiRotationTimer: dynamic = null
    private var nextCursor: String? = null
    private var loading = false
    private var loaded = false
    private var open = false
    private var removeHistoryEntry: (() -> Unit)? = null
    private val keyHandler: (dynamic) -> Unit = { event ->
        if (event.key == "Escape" && open) {
            event.preventDefault()
            closeOverlay(updateHistory = true)
            input.asDynamic().blur()
        }
    }

    init {
        input.setAttribute("type", "text")
        input.setAttribute("maxlength", Limits.DOING_NOW_NAME_MAX.toString())
        input.setAttribute("placeholder", Town.t("doingNowPlaceholder"))
        input.setAttribute("aria-label", Town.t("doingNowPlaceholder"))
        input.setAttribute("autocomplete", "off")
        input.asDynamic().required = false
        hintEmoji.setAttribute("aria-hidden", "true")
        clearButton.setAttribute("type", "button")
        clearButton.setAttribute("aria-label", "Clear all")
        clearButton.asDynamic().innerHTML = """
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18" fill="none" stroke="currentColor" stroke-linecap="round" stroke-width="2.5"/></svg>
        """.trimIndent()
        clearButton.asDynamic().hidden = true
        clearButton.asDynamic().addEventListener("mousedown", { event: dynamic -> event.preventDefault() })
        clearButton.onClick {
            input.asDynamic().value = ""
            updateShareButton()
            input.asDynamic().focus()
            input.asDynamic().setSelectionRange(0, 0)
        }
        shareButton.asDynamic().innerHTML = """
            <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M12 22a2.2 2.2 0 0 0 2.2-2.2H9.8A2.2 2.2 0 0 0 12 22zm7-6.2V11a7 7 0 0 0-5-6.7V3.8a2 2 0 1 0-4 0v.5A7 7 0 0 0 5 11v4.8L3 18v1h18v-1l-2-2.2z"/></svg>
        """.trimIndent()
        shareButton.setAttribute("type", "submit")
        shareButton.setAttribute("aria-label", Town.t("send"))
        inputWrap.appendChild(input)
        inputWrap.appendChild(hintEmoji)
        inputWrap.appendChild(clearButton)
        entry.appendChild(inputWrap)
        entry.appendChild(shareButton)
        val close = el("button", "icon-btn sheet-close doing-now-close", text = "×")
        close.setAttribute("type", "button")
        close.setAttribute("aria-label", Town.t("close"))
        close.onClick { closeOverlay(updateHistory = true) }
        overlay.appendChild(close)
        overlay.appendChild(chips)
        chips.appendChild(empty)
        root.appendChild(overlay)
        root.appendChild(entry)
        if (showHow()) {
            rememberHowDismissed()
            val dismiss = el("button", "doing-now-how-close", text = "×")
            dismiss.setAttribute("type", "button")
            dismiss.setAttribute("aria-label", Town.t("close"))
            dismiss.onClick {
                rememberHowDismissed()
                how.asDynamic().remove()
            }
            how.appendChild(dismiss)
            root.appendChild(how)
        }

        input.asDynamic().addEventListener("focus", { _: dynamic -> openOverlay() })
        input.asDynamic().addEventListener("blur", { event: dynamic ->
            val nextTarget = event.relatedTarget
            if (nextTarget == null || overlay.asDynamic().contains(nextTarget) != true) {
                closeOverlay(updateHistory = true)
            }
        })
        input.asDynamic().addEventListener("input", { _: dynamic -> updateShareButton() })
        entry.asDynamic().addEventListener("submit", { event: dynamic ->
            event.preventDefault()
            submit()
        })
        overlay.asDynamic().addEventListener("scroll", { _: dynamic -> loadNearEnd() })
        document.asDynamic().addEventListener("keydown", keyHandler)
        emojiRotationTimer = window.asDynamic().setInterval({
            if (emojis.size > 1) {
                emojiIndex = (emojiIndex + 1) % emojis.size
                updateHintEmoji()
            }
        }, 1_400)
        loadPage(null)
    }

    fun destroyForRouteChange() {
        closeOverlay(updateHistory = false)
        document.asDynamic().removeEventListener("keydown", keyHandler)
        timers.forEach { window.asDynamic().clearTimeout(it) }
        timers.clear()
        if (emojiRotationTimer != null) {
            window.asDynamic().clearInterval(emojiRotationTimer)
            emojiRotationTimer = null
        }
    }


    private fun openOverlay() {
        if (open) return
        open = true
        root.asDynamic().classList.add("is-doing-now-open")
        removeHistoryEntry = pushOverlayHistory(
            onPop = {
                closeOverlay(updateHistory = false)
                input.asDynamic().blur()
            },
            onRouteChange = { closeOverlay(updateHistory = false) },
        )
        if (!loaded) loadPage(null)
    }

    private fun closeOverlay(updateHistory: Boolean) {
        if (!open) return
        open = false
        root.asDynamic().classList.remove("is-doing-now-open")
        val remove = removeHistoryEntry
        removeHistoryEntry = null
        if (updateHistory && remove != null) popOverlayHistory(remove) else remove?.invoke()
        if (updateHistory) input.asDynamic().blur()
    }

    private fun updateShareButton() {
        val visible = input.asDynamic().value.toString().trim().isNotBlank()
        shareButton.asDynamic().classList.toggle("is-visible", visible)
        updateHintEmoji()
    }

    private fun updateHintEmoji() {
        val emoji = emojis.getOrNull(emojiIndex)
        val hasText = input.asDynamic().value.toString().isNotBlank()
        val showEmoji = !hasText && emoji != null
        hintEmoji.textContent = if (showEmoji) emoji else ""
        hintEmoji.asDynamic().hidden = !showEmoji
        clearButton.asDynamic().hidden = !hasText
    }

    private fun submit() {
        val name = input.asDynamic().value.toString().trim().replace(Regex("\\s+"), " ")
        if (name.isBlank()) return
        if (Town.me == null) {
            showAuthDialog(host, onSuccess = ::submit)
            return
        }
        shareButton.setAttribute("disabled", "disabled")
        http("POST", "/api/doing-nows", """{"name":${jsonStringify(name.asDynamic())}}""") { status, body ->
            shareButton.removeAttribute("disabled")
            if (status !in 200..299) {
                toast(host, errorText(body, status))
                return@http
            }
            playDoingNowSendSound()
            input.asDynamic().value = ""
            updateShareButton()
            toast(host, Town.t("doingNowSent"))
            chips.clear()
            emojis.clear()
            emojiIndex = 0
            empty.asDynamic().hidden = false
            chips.appendChild(empty)
            nextCursor = null
            loaded = false
            loadPage(null)
        }
    }

    private fun loadPage(cursor: String?) {
        if (loading) return
        loading = true
        val query = buildString {
            append("/api/doing-nows?limit=")
            append(Limits.DOING_NOW_PAGE_SIZE)
            if (!cursor.isNullOrBlank()) append("&cursor=${encodeQuery(cursor)}")
        }
        http("GET", query) { status, body ->
            loading = false
            if (status != 200) {
                if (!loaded) {
                    empty.textContent = errorText(body, status)
                    chips.appendChild(empty)
                }
                return@http
            }
            val page = parseJson(body)
            val values = page.doingNows
            val length = values.length as Int
            if (loaded && empty.parentNode != null) empty.asDynamic().remove()
            if (length == 0 && !loaded) {
                empty.textContent = Town.t("noDoingNows")
                chips.appendChild(empty)
            } else {
                if (empty.parentNode != null) empty.asDynamic().remove()
                for (index in 0 until length) appendChip(values[index])
            }
            nextCursor = page.nextCursor as? String
            loaded = true
        }
    }

    private fun appendChip(item: dynamic) {
        val id = item.id as? String ?: return
        val chip = el("div", "doing-now-item")
        val main = el("button", "doing-now-bell-main")
        main.setAttribute("type", "button")
        val shape = el("span", "doing-now-bell-shape")
        shape.setAttribute("aria-hidden", "true")
        shape.asDynamic().innerHTML = """
            <svg viewBox="0 0 100 90" preserveAspectRatio="none" aria-hidden="true"><path vector-effect="non-scaling-stroke" d="M50 4A5.5 5.5 0 0 1 55.5 9.5V11C60 12.5 78 22 78 34C78 46 88 46 88 56V70Q88 76 82 76H18Q12 76 12 70V56C12 46 22 46 22 34C22 22 40 12.5 44.5 11V9.5A5.5 5.5 0 0 1 50 4Z"/><path class="doing-now-bell-clapper" vector-effect="non-scaling-stroke" d="M40 76a10 10 0 0 0 20 0z"/></svg>
        """.trimIndent()
        val emojiText = item.emoji as? String ?: "✨"
        val emoji = el("span", "doing-now-bell-emoji", text = emojiText)
        emoji.setAttribute("aria-hidden", "true")
        if (emojiText.isNotBlank()) emojis += emojiText
        updateHintEmoji()
        val name = item.name as? String ?: ""
        main.appendChild(shape)
        main.appendChild(emoji)
        main.appendChild(el("span", "doing-now-bell-name", text = name))
        main.onClick {
            shake(main)
            val currentText = input.asDynamic().value.toString()
            val nextText = if (currentText.isBlank()) {
                name
            } else {
                "${currentText.trimEnd()}, $name"
            }.take(Limits.DOING_NOW_NAME_MAX)
            input.asDynamic().value = nextText
            updateShareButton()
            input.asDynamic().focus()
            input.asDynamic().setSelectionRange(nextText.length, nextText.length)
        }

        val footer = el("div", "doing-now-item-footer")
        val memberCount = el("span", "doing-now-item-count", text = num(item.memberCount).toLong().toString())
        memberCount.setAttribute("aria-label", Town.t("wantMembersCount", mapOf("count" to memberCount.textContent.orEmpty())))
        var notificationsOn = item.notificationsEnabled == true
        chip.asDynamic().classList.toggle("notifications-on", notificationsOn)
        val toggle = el("button", "doing-now-toggle")
        toggle.setAttribute("type", "button")
        toggle.setAttribute("aria-label", Town.t(if (notificationsOn) "doingNowNotificationsOn" else "doingNowNotificationsOff"))
        toggle.asDynamic().innerHTML = """
            <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M12 22a2.2 2.2 0 0 0 2.2-2.2H9.8A2.2 2.2 0 0 0 12 22zm7-6.2V11a7 7 0 0 0-5-6.7V3.8a2 2 0 1 0-4 0v.5A7 7 0 0 0 5 11v4.8L3 18v1h18v-1l-2-2.2z"/><path class="doing-now-toggle-slash" d="M4 4l16 16" fill="none" stroke="currentColor" stroke-linecap="round" stroke-width="2.5"/></svg>
        """.trimIndent()
        toggle.onClick {
            val requested = !notificationsOn
            if (Town.me == null) {
                showAuthDialog(host, onSuccess = {
                    toggleNotifications(id, requested, chip, main, toggle, memberCount) { notificationsOn = it }
                })
            } else {
                toggleNotifications(id, requested, chip, main, toggle, memberCount) { notificationsOn = it }
            }
        }
        footer.appendChild(memberCount)
        footer.appendChild(toggle)
        chip.appendChild(main)
        chip.appendChild(footer)
        chips.appendChild(chip)
    }

    private fun shake(bell: HTMLElement) {
        bell.asDynamic().classList.remove("jiggle")
        bell.asDynamic().offsetWidth
        bell.asDynamic().classList.add("jiggle")
        timers.add(window.asDynamic().setTimeout({ bell.asDynamic().classList.remove("jiggle") }, 650))
    }

    private fun toggleNotifications(
        id: String,
        enabled: Boolean,
        chip: HTMLElement,
        bellMain: HTMLElement,
        toggle: HTMLElement,
        memberCount: HTMLElement,
        onUpdated: (Boolean) -> Unit,
    ) {
        toggle.setAttribute("disabled", "disabled")
        shake(bellMain)
        playDoingNowToggleSound(enabled)
        http("POST", "/api/doing-nows/${encodeQuery(id)}/notifications", """{"enabled":$enabled}""") { status, body ->
            toggle.removeAttribute("disabled")
            if (status !in 200..299) {
                toast(host, errorText(body, status))
                return@http
            }
            val updated = parseJson(body)
            val isEnabled = updated.notificationsEnabled == true
            onUpdated(isEnabled)
            chip.asDynamic().classList.toggle("notifications-on", isEnabled)
            toggle.setAttribute("aria-label", Town.t(if (isEnabled) "doingNowNotificationsOn" else "doingNowNotificationsOff"))
            memberCount.textContent = num(updated.memberCount).toLong().toString()
        }
    }

    private fun playDoingNowToggleSound(enabled: Boolean) {
        try {
            val context = js("new (window.AudioContext || window.webkitAudioContext)()")
            if (context.state == "suspended") context.resume()
            val frequencies = if (enabled) doubleArrayOf(784.0, 1174.66) else doubleArrayOf(698.46, 523.25)
            val start = context.currentTime as Double
            for (index in frequencies.indices) {
                val noteStart = start + index * 0.09
                val oscillator = context.createOscillator()
                val gain = context.createGain()
                oscillator.type = "triangle"
                oscillator.frequency.setValueAtTime(frequencies[index], noteStart)
                gain.gain.setValueAtTime(0.0001, noteStart)
                gain.gain.exponentialRampToValueAtTime(if (enabled) 0.055 else 0.04, noteStart + 0.012)
                gain.gain.exponentialRampToValueAtTime(0.0001, noteStart + 0.075)
                oscillator.connect(gain)
                gain.connect(context.destination)
                oscillator.start(noteStart)
                oscillator.stop(noteStart + 0.08)
            }
            window.asDynamic().setTimeout({ context.close() }, 300)
        } catch (_: Throwable) {
        }
    }

    private fun playDoingNowSendSound() {
        try {
            val context = js("new (window.AudioContext || window.webkitAudioContext)()")
            if (context.state == "suspended") context.resume()
            val frequencies = doubleArrayOf(659.25, 830.61, 987.77)
            val start = context.currentTime as Double
            for (index in frequencies.indices) {
                val noteStart = start + index * 0.11
                val oscillator = context.createOscillator()
                val gain = context.createGain()
                oscillator.type = "triangle"
                oscillator.frequency.setValueAtTime(frequencies[index], noteStart)
                gain.gain.setValueAtTime(0.0001, noteStart)
                gain.gain.exponentialRampToValueAtTime(0.065, noteStart + 0.012)
                gain.gain.exponentialRampToValueAtTime(0.0001, noteStart + 0.1)
                oscillator.connect(gain)
                gain.connect(context.destination)
                oscillator.start(noteStart)
                oscillator.stop(noteStart + 0.11)
            }
            window.asDynamic().setTimeout({ context.close() }, 500)
        } catch (_: Throwable) {
        }
    }

    private fun loadNearEnd() {
        val offset = num(overlay.asDynamic().scrollHeight) - num(overlay.asDynamic().scrollTop) - num(overlay.asDynamic().clientHeight)
        if (offset < 240.0 && !nextCursor.isNullOrBlank()) loadPage(nextCursor)
    }

    private fun showHow(): Boolean = try {
        window.asDynamic().localStorage.getItem("saigon.doing-now-how-dismissed") != "1"
    } catch (_: Exception) {
        false
    }

    private fun rememberHowDismissed() {
        try {
            window.asDynamic().localStorage.setItem("saigon.doing-now-how-dismissed", "1")
        } catch (_: Exception) {
        }
    }
}