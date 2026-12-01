@file:OptIn(ExperimentalWasmJsInterop::class)

package quest.saigon.web

import quest.saigon.AppRoute
import quest.saigon.matchAppRoute
import web.events.EventHandler
import web.history.history
import web.location.location
import web.window.window
import kotlin.js.ExperimentalWasmJsInterop

class HistoryRouter(
    private val onRoute: (AppRoute) -> Unit,
) {
    private val appPaths = mutableListOf<String>()
    private var appPathIndex = -1

    fun start() {
        if (appPaths.isEmpty()) {
            appPaths += currentPath()
            appPathIndex = 0
        }
        window.onpopstate = EventHandler {
            if (consumeSheetBack()) return@EventHandler
            emit()
        }
        emit()
    }

    fun navigate(path: String, replace: Boolean = false) {
        if (replace) {
            history.replaceState(null, "", path)
            if (appPathIndex >= 0) appPaths[appPathIndex] = path
        } else {
            history.pushState(null, "", path)
            while (appPaths.lastIndex > appPathIndex) appPaths.removeAt(appPaths.lastIndex)
            appPaths += path
            appPathIndex = appPaths.lastIndex
        }
        emit()
    }

    fun back(fallbackPath: String = "/discover") {
        if (appPathIndex > 0) {
            history.back()
        } else {
            navigate(fallbackPath, replace = true)
        }
    }

    fun currentPath(): String = location.pathname

    private fun emit() {
        val current = currentPath()
        val knownIndex = appPaths.indexOfLast { it == current }
        if (knownIndex >= 0) {
            appPathIndex = knownIndex
        } else {
            while (appPaths.lastIndex > appPathIndex) appPaths.removeAt(appPaths.lastIndex)
            appPaths += current
            appPathIndex = appPaths.lastIndex
        }
        clearSheetStack()
        onRoute(matchAppRoute(current))
    }
}
