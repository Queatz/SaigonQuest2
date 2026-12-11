package quest.saigon.http

import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveMultipart
import io.ktor.server.request.receiveText
import io.ktor.server.response.cacheControl
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import quest.saigon.maps.isGooglePlacePhotoName
import io.ktor.utils.io.jvm.javaio.toInputStream
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.delay
import com.fasterxml.jackson.databind.JsonNode
import quest.saigon.AppConfig
import quest.saigon.CallToAction
import quest.saigon.CheckIns
import quest.saigon.Limits
import quest.saigon.MusicNames
import quest.saigon.PhoneNumbers
import quest.saigon.Language
import quest.saigon.languagePreference
import quest.saigon.resolveLanguage
import quest.saigon.ai.AvatarPrompts
import quest.saigon.media.ImageOps
import quest.saigon.town.ActivityScheduleSlot
import quest.saigon.town.ActivityView
import quest.saigon.town.AdminPost
import quest.saigon.town.AdminUser
import quest.saigon.town.AvatarRecord
import quest.saigon.town.AvatarStatus
import quest.saigon.town.ChatMemberView
import quest.saigon.town.ChatService
import quest.saigon.town.ChatType
import quest.saigon.town.CheckInView
import quest.saigon.town.CommentItem
import quest.saigon.town.CommentService
import quest.saigon.town.CurrentStatusView
import quest.saigon.town.FcmTokenRecord
import quest.saigon.town.FriendNotifications
import quest.saigon.town.FeatureSuggestionView
import quest.saigon.town.FeedItem
import quest.saigon.town.LocationDescriptionRecord
import quest.saigon.town.MusicRecord
import quest.saigon.town.MusicStatus
import quest.saigon.town.OwnedPost
import quest.saigon.town.ProductOrderRecord
import quest.saigon.town.ProductOrderView
import quest.saigon.town.ProductRecord
import quest.saigon.town.ProposalView
import quest.saigon.town.PostRecord
import quest.saigon.town.PlaceSuggestion
import quest.saigon.town.PushSubscriptionRecord
import quest.saigon.town.TownException
import quest.saigon.town.SaigonDays
import quest.saigon.town.TownServices
import quest.saigon.town.ThingView
import quest.saigon.town.TopicRecord
import quest.saigon.town.TranslationService
import quest.saigon.town.UpdateItem
import quest.saigon.town.UpdateTargetType
import quest.saigon.town.UserPhotoRecord
import quest.saigon.town.UserRecord
import quest.saigon.town.WantRecord
import quest.saigon.town.WantView
import quest.saigon.town.locationIdentityKey
import java.io.ByteArrayOutputStream
import java.io.File

private const val SESSION_COOKIE = "sq_session"
private const val SESSION_SECONDS = 30 * 24 * 60 * 60
private const val MAX_UPLOAD = 12_000_000

fun Route.townApi(services: TownServices) {
    post("/auth/register") {
        val body = Jsons.parse(call.receiveText())
        val name = cleanName(Jsons.text(body, "name")) ?: return@post call.fail("invalid_name")
        val phone = PhoneNumbers.canonicalize(Jsons.text(body, "phone")) ?: return@post call.fail("invalid_phone")
        val password = Jsons.text(body, "password")
        if (password.length !in Limits.PASSWORD_MIN..Limits.PASSWORD_MAX) return@post call.fail("invalid_password")
        val user = try {
            services.repo.createUser(phone, quest.saigon.auth.PasswordHasher.hash(password), name, services.clock())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        val responseUser = call.markAndroidLaunchIfNeeded(services, user)
        val token = call.session(services, user.id)
        call.respondJson(mePayload(responseUser, services) + ("token" to token))
    }

    post("/auth/login") {
        val body = Jsons.parse(call.receiveText())
        val phone = PhoneNumbers.canonicalize(Jsons.text(body, "phone")) ?: return@post call.fail("bad_credentials")
        val password = Jsons.text(body, "password")
        val user = services.repo.findUserByPhone(phone)
        if (user == null || !quest.saigon.auth.PasswordHasher.verify(password, user.passwordHash)) {
            return@post call.fail("bad_credentials")
        }
        val responseUser = call.markAndroidLaunchIfNeeded(services, user)
        val token = call.session(services, user.id)
        call.respondJson(mePayload(responseUser, services) + ("token" to token))
    }

    post("/auth/logout") {
        setOfNotNull(call.bearerToken(), call.requestCookie()).forEach(services.repo::deleteSession)
        call.clearSession(services)
        call.respondJson(mapOf("ok" to true))
    }

    get("/stats") {
        val days = services.repo.statsByDay(services.clock())
        val allTime = services.repo.allTimeStats()
        call.respondJson(
            mapOf(
                "timezone" to "UTC+7",
                "totalUsers" to allTime.totalUsers,
                "totalPosts" to allTime.totalPosts,
                "days" to days.map { row ->
                    mapOf(
                        "day" to row.day,
                        "visitorVisits" to row.visitorVisits,
                        "userVisits" to row.userVisits,
                        "uniqueUserVisits" to row.uniqueUserVisits,
                        "posts" to row.posts,
                        "newUsers" to row.newUsers,
                        "replyClicks" to row.replyClicks,
                        "shareClicks" to row.shareClicks,
                        "postViews" to row.postViews,
                    )
                },
            ),
        )
    }

    post("/stats/visit") {
        val user = call.user(services)
        user?.let { call.markAndroidLaunchIfNeeded(services, it) }
        val ip = clientIp(call, services.config.trustProxy)
        if (services.visitLimiter.allow(user?.id ?: ip)) {
            services.repo.recordVisit(user?.id, services.clock())
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/me") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.respondJson(mePayload(user, services))
    }

    patch("/me") {
        val current = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        var next = current
        if (body.has("name")) {
            next = next.copy(name = cleanName(Jsons.text(body, "name")) ?: return@patch call.fail("invalid_name"))
        }
        if (body.has("location")) {
            val location = Jsons.text(body, "location")
            if (location.length > Limits.LOCATION_MAX) return@patch call.fail("invalid_location")
            val placeId = cleanPlaceId(Jsons.text(body, "placeId"))
            val locationId = cleanLocationId(Jsons.text(body, "locationId"))
            val customLocation = locationId?.let(services.repo::findUserLocation)
            if (locationId != null && (customLocation == null || placeId != null ||
                    !customLocation.name.equals(location.trim(), ignoreCase = true))) {
                return@patch call.fail("invalid_location")
            }
            val latRaw = Jsons.text(body, "lat")
            val lngRaw = Jsons.text(body, "lng")
            val lat = if (latRaw.isBlank()) null else parseLatitude(latRaw) ?: return@patch call.fail("invalid_location")
            val lng = if (lngRaw.isBlank()) null else parseLongitude(lngRaw) ?: return@patch call.fail("invalid_location")
            if ((lat == null) != (lng == null)) return@patch call.fail("invalid_location")
            next = next.copy(
                location = customLocation?.name ?: location,
                placeId = placeId,
                locationId = customLocation?.id,
                lat = customLocation?.lat ?: lat,
                lng = customLocation?.lng ?: lng,
            )
        }
        if (body.has("intro")) {
            next = next.copy(intro = cleanIntro(Jsons.text(body, "intro")) ?: return@patch call.fail("invalid_intro"))
        }
        if (body.has("language")) {
            val language = languagePreference(Jsons.text(body, "language")) ?: return@patch call.fail("invalid_language")
            next = next.copy(language = language)
        }
        if (body.has("phone")) {
            val phone = PhoneNumbers.canonicalize(Jsons.text(body, "phone")) ?: return@patch call.fail("invalid_phone")
            next = next.copy(phone = phone)
        }
        if (body.has("selectedTopics")) {
            next = next.copy(selectedTopics = parsePrefList(body, "selectedTopics"))
        }
        if (body.has("dismissedPlans")) {
            next = next.copy(dismissedPlans = parsePrefList(body, "dismissedPlans"))
        }
        try {
            services.repo.updateUser(next)
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(mePayload(services.repo.findUser(next.id) ?: next, services))
    }

    post("/me/photo") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val bytes = call.fileBytes("photo") ?: return@post call.fail("photo_required")
        val stored = try {
            services.uploads.writeProfile(services.images.prepareProfilePhoto(bytes))
        } catch (_: Exception) {
            return@post call.fail("invalid_photo")
        }
        val updated = user.copy(profilePhotoPath = stored)
        services.repo.updateUser(updated)
        try {
            services.avatars.enqueue(updated, AvatarPrompts.WAVE_HELLO)
        } catch (_: TownException) {
        }
        call.respondJson(mePayload(updated, services))
    }

    get("/me/photo") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val path = user.profilePhotoPath ?: return@get call.fail("not_found")
        val file = services.uploads.resolve(path) ?: return@get call.fail("not_found")
        call.response.headers.append("Cache-Control", "private, no-store")
        call.respondBytes(file.readBytes(), ContentType.Image.JPEG)
    }

    get("/me/posts") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.repo.postsByUser(user.id, call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "posts" to page.items.map(::ownedPostPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/products") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.products.list(user.id, call.request.queryParameters["cursor"], limit)
        call.respondJson(mapOf("products" to page.items.map { productPayload(it, user) }, "count" to page.count, "nextCursor" to page.nextCursor))
    }

    get("/me/products") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.products.list(user.id, call.request.queryParameters["cursor"], limit)
        call.respondJson(mapOf("products" to page.items.map { productPayload(it, user) }, "count" to page.count, "nextCursor" to page.nextCursor))
    }

    get("/me/activities") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val (items, next) = services.activities.mine(user, call.request.queryParameters["cursor"], limit)
        call.respondJson(mapOf("activities" to items.map(::activityPayload), "nextCursor" to next))
    }

    get("/users/{id}/activities") {
        val id = call.parameters["id"].orEmpty()
        if (services.repo.findUser(id) == null) return@get call.fail("not_found")
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val (items, next) = services.activities.interestedByUser(
            id,
            viewer?.id,
            call.request.queryParameters["cursor"],
            limit,
        )
        call.respondJson(mapOf("activities" to items.map(::activityPayload), "nextCursor" to next))
    }

    get("/users/{id}/products") {
        val id = call.parameters["id"].orEmpty()
        val seller = services.repo.findUser(id) ?: return@get call.fail("not_found")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.products.list(id, call.request.queryParameters["cursor"], limit)
        call.respondJson(mapOf("products" to page.items.map { productPayload(it, seller) }, "count" to page.count, "nextCursor" to page.nextCursor))
    }

    get("/products/search") {
        val query = call.request.queryParameters["q"].orEmpty().trim()
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 50
        val page = services.repo.searchProducts(query, call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "products" to page.items.map { product -> productPayload(product, services.repo.findUser(product.userId)) },
                "count" to page.count,
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/products/{id}") {
        val product = services.repo.findProduct(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        call.respondJson(productPayload(product, services.repo.findUser(product.userId)))
    }

    post("/products") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val parts = call.formParts()
        val price = try {
            parseVnd(parts.text("price")) ?: return@post call.fail("invalid_product_price")
        } catch (_: TownException) {
            return@post call.fail("invalid_product_price")
        }
        val paths = try {
            productPhotoPaths(services, parts.files("photos"))
        } catch (_: Exception) {
            return@post call.fail("invalid_photo")
        }
        val product = try {
            services.products.create(user, parts.text("name"), price, parts.text("category"), parts.text("description"), paths)
        } catch (error: TownException) {
            paths.forEach(services.uploads::delete)
            return@post call.fail(error.code)
        }
        call.respondJson(productPayload(product, user), HttpStatusCode.Created)
    }

    patch("/products/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val id = call.parameters["id"].orEmpty()
        val current = services.repo.findProduct(id) ?: return@patch call.fail("not_found")
        if (current.userId != user.id) return@patch call.fail("not_found")
        val parts = call.formParts()
        val price = try {
            parseVnd(parts.text("price")) ?: return@patch call.fail("invalid_product_price")
        } catch (_: TownException) {
            return@patch call.fail("invalid_product_price")
        }
        val uploadedPaths = try {
            productPhotoPaths(services, parts.files("photos"))
        } catch (_: Exception) {
            return@patch call.fail("invalid_photo")
        }
        val photoOrder = parts.text("photoOrder")
        val paths = try {
            if (photoOrder.isBlank()) {
                when {
                    uploadedPaths.isNotEmpty() -> uploadedPaths
                    parts.text("removePhotos") == "true" -> emptyList()
                    else -> current.photoPaths
                }
            } else {
                val order = Jsons.parse(photoOrder)
                if (!order.isArray) throw TownException("invalid_photo")
                val usedUploads = mutableSetOf<Int>()
                val orderedPaths = mutableListOf<String>()
                order.forEach { item ->
                    val token = item.asText()
                    if (token.startsWith("new:")) {
                        val index = token.removePrefix("new:").toIntOrNull()
                        if (index == null || index !in uploadedPaths.indices || !usedUploads.add(index)) {
                            throw TownException("invalid_photo")
                        }
                        orderedPaths += uploadedPaths[index]
                    } else {
                        val path = current.photoPaths.firstOrNull { "/media/$it" == token }
                            ?: throw TownException("invalid_photo")
                        if (orderedPaths.contains(path)) throw TownException("invalid_photo")
                        orderedPaths += path
                    }
                }
                if (usedUploads.size != uploadedPaths.size) throw TownException("invalid_photo")
                if (orderedPaths.size > Limits.PHOTOS_MAX) throw TownException("too_many_photos")
                orderedPaths
            }
        } catch (error: TownException) {
            uploadedPaths.forEach(services.uploads::delete)
            return@patch call.fail(error.code)
        } catch (_: Exception) {
            uploadedPaths.forEach(services.uploads::delete)
            return@patch call.fail("invalid_photo")
        }
        val product = try {
            services.products.update(user, id, parts.text("name"), price, parts.text("category"), parts.text("description"), paths)
        } catch (error: TownException) {
            (paths - current.photoPaths.toSet()).forEach(services.uploads::delete)
            return@patch call.fail(error.code)
        }
        call.respondJson(productPayload(product, user))
    }

    delete("/products/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.products.delete(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    post("/products/{id}/orders") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val order = try {
            services.products.order(
                user,
                call.parameters["id"].orEmpty(),
                Jsons.text(body, "contactMethod"),
                Jsons.text(body, "message"),
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(productOrderPayload(order), HttpStatusCode.Created)
    }

    get("/me/orders") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.products.orders(user, call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "orders" to page.items.map(::productOrderViewPayload),
                "nextCursor" to page.nextCursor,
                "openCount" to page.openCount,
            ),
        )
    }

    patch("/orders/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val view = try {
            services.products.resolve(user, call.parameters["id"].orEmpty(), body.path("resolved").asBoolean(false))
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(productOrderViewPayload(view))
    }

    get("/features") {
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 200) ?: 20
        val openOnly = call.request.queryParameters["open"].orEmpty().let {
            it == "1" || it.equals("true", true)
        }
        call.respondJson(
            mapOf("features" to services.repo.featureSuggestions(viewer?.id, limit, openOnly).map(::featurePayload)),
        )
    }

    post("/features") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val text = cleanFeature(Jsons.text(Jsons.parse(call.receiveText()), "text"))
            ?: return@post call.fail("invalid_feature")
        if (text.isEmpty()) return@post call.fail("invalid_feature")
        val stored = services.repo.insertFeatureSuggestion(user.id, text, services.clock())
        val view = services.repo.featureSuggestionView(stored.id, user.id) ?: FeatureSuggestionView(
            id = stored.id,
            text = stored.text,
            voteCount = 0,
            voted = false,
            resolved = false,
            createdAt = stored.createdAt,
        )
        call.respondJson(featurePayload(view), HttpStatusCode.Created)
    }

    post("/features/{id}/vote") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val view = services.repo.toggleFeatureVote(call.parameters["id"].orEmpty(), user.id, services.clock())
            ?: return@post call.fail("not_found")
        call.respondJson(featurePayload(view))
    }

    post("/features/{id}/resolve") {
        val admin = call.requireAdmin(services) ?: return@post
        val id = call.parameters["id"].orEmpty()
        services.repo.resolveFeatureSuggestion(id, services.clock()) ?: return@post call.fail("not_found")
        val view = services.repo.featureSuggestionView(id, admin.id) ?: return@post call.fail("not_found")
        call.respondJson(featurePayload(view))
    }

    delete("/features/{id}") {
        call.requireAdmin(services) ?: return@delete
        if (!services.repo.deleteFeatureSuggestion(call.parameters["id"].orEmpty())) {
            return@delete call.fail("not_found")
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/avatars") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.respondJson(mapOf("avatars" to services.repo.avatarsFor(user.id).map(::avatarPayload)))
    }

    get("/avatars/{id}") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val avatar = services.repo.findAvatar(call.parameters["id"].orEmpty())
        if (avatar == null || avatar.userId != user.id) return@get call.fail("not_found")
        call.respondJson(avatarPayload(avatar))
    }

    post("/avatars") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val prompt = Jsons.text(Jsons.parse(call.receiveText()), "prompt")
        if (prompt.length !in 1..Limits.PROMPT_MAX) return@post call.fail("invalid_prompt")
        val avatar = try {
            services.avatars.enqueue(user, prompt)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(avatarPayload(avatar), HttpStatusCode.Accepted)
    }

    post("/avatars/{id}/retry") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val avatar = try {
            services.avatars.retry(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(avatarPayload(avatar), HttpStatusCode.Accepted)
    }

    delete("/avatars/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.avatars.delete(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/music") {
        call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.repo.searchMusic(
            call.request.queryParameters["q"].orEmpty(),
            call.request.queryParameters["cursor"],
            limit,
        )
        call.respondJson(
            mapOf(
                "music" to page.items.map(::musicPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/me/music") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.respondJson(mapOf("music" to services.repo.musicsFor(user.id).map(::musicPayload)))
    }

    get("/music/{id}") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val music = services.repo.findMusic(call.parameters["id"].orEmpty())
        if (music == null || music.userId != user.id) return@get call.fail("not_found")
        call.respondJson(musicPayload(music))
    }

    post("/music") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val prompt = Jsons.text(body, "prompt")
        if (prompt.length !in 1..Limits.MUSIC_PROMPT_MAX) return@post call.fail("invalid_music_prompt")
        val gender = Jsons.text(body, "gender").lowercase().ifBlank { null }
        if (gender != null && gender != "male" && gender != "female") return@post call.fail("invalid_gender")
        val instrumental = body.path("instrumental").asBoolean(false)
        val music = try {
            services.music.enqueue(user, prompt, gender, instrumental)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(musicPayload(music), HttpStatusCode.Accepted)
    }

    post("/music/{id}/retry") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val music = try {
            services.music.retry(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(musicPayload(music), HttpStatusCode.Accepted)
    }

    patch("/music/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val name = MusicNames.cleanTitle(Jsons.text(body, "name")) ?: return@patch call.fail("invalid_music_name")
        val music = try {
            services.music.rename(user, call.parameters["id"].orEmpty(), name)
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(musicPayload(music))
    }

    delete("/music/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.music.delete(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/config") {
        call.respondJson(
            mapOf(
                "mapsKey" to services.config.googleMapsApiKey,
            ),
        )
    }

    get("/posts") {
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 20) ?: Limits.FEED_PAGE_SIZE
        val viewer = call.user(services)
        val page = services.repo.feed(call.request.queryParameters["cursor"], limit, viewer?.id)
        call.respondJson(
            mapOf(
                "posts" to page.items.map(::postPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/checkins") {
        val viewer = call.user(services)
        val activityFlags = services.repo.activityLocationFlags()
        val checkIns = services.repo.activeCheckIns(services.clock(), viewer?.id).map { checkIn ->
            val activitySummary = when {
                !checkIn.locationId.isNullOrBlank() -> activityFlags.locationActivities[checkIn.locationId]
                !checkIn.placeId.isNullOrBlank() -> activityFlags.placeActivities[checkIn.placeId]
                else -> null
            }
            val locationName = checkIn.locationId?.let { services.repo.findUserLocation(it)?.name } ?: checkIn.location
            checkIn.copy(
                postCount = services.repo.countPostsAtPlace(locationName, checkIn.placeId, viewer?.id, checkIn.locationId),
                activityCount = activitySummary?.count ?: 0,
                activityEmojis = activitySummary?.emojis.orEmpty(),
                hasActivities = activitySummary != null,
                photoPath = services.repo.latestPostPhotoAtPlace(locationName, checkIn.placeId, viewer?.id, checkIn.locationId),
            )
        }
        call.respondJson(
            mapOf("checkIns" to checkIns.map(::checkInPayload)),
        )
    }

    patch("/posts/{id}/checkin") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        if (user.paused) return@patch call.fail("account_paused")
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@patch call.fail("not_found")
        if (post.userId != user.id) return@patch call.fail("not_found")
        val now = services.clock()
        if ((post.checkInUntilAt ?: 0L) <= now || post.lat == null || post.lng == null) {
            return@patch call.fail("invalid_check_in")
        }
        val body = Jsons.parse(call.receiveText())
        val minutes = Jsons.text(body, "checkInMinutes").toIntOrNull()
            ?.takeIf { it in CheckIns.durationOptionsMinutes }
            ?: return@patch call.fail("invalid_check_in")
        val untilAt = CheckIns.endAt(now, minutes) ?: return@patch call.fail("invalid_check_in")
        services.repo.updatePostCheckInUntil(post.id, untilAt)
        call.respondJson(mapOf("ok" to true, "untilAt" to untilAt))
    }

    delete("/posts/{id}/checkin") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@delete call.fail("not_found")
        if (post.userId != user.id) return@delete call.fail("not_found")
        if ((post.checkInUntilAt ?: 0L) <= services.clock() || post.lat == null || post.lng == null) {
            return@delete call.fail("invalid_check_in")
        }
        services.repo.updatePostCheckInUntil(post.id, null)
        call.respondJson(mapOf("ok" to true))
    }

    post("/posts") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val form = call.formParts()
        val message = form.text("message").trim()
        if (message.length !in 1..Limits.MESSAGE_MAX) return@post call.fail("invalid_message")
        val avatarId = form.text("avatarId").trim().ifBlank { null }
        val avatar = avatarId?.let { services.repo.findAvatar(it) }
        if (avatarId != null && (avatar == null || avatar.userId != user.id || avatar.status != AvatarStatus.READY || avatar.imagePath == null)) {
            return@post call.fail("avatar_required")
        }
        var location = form.text("location").trim().ifBlank { user.location.trim() }
        if (location.isEmpty() || location.length > Limits.LOCATION_MAX) return@post call.fail("invalid_location")
        val firstCommentRaw = form.text("firstComment")
        val firstComment = if (firstCommentRaw.isBlank()) {
            null
        } else {
            CommentService.cleanComment(firstCommentRaw) ?: return@post call.fail("invalid_comment")
        }
        val musicId = form.text("musicId").trim().ifBlank { null }
        val music = musicId?.let { services.repo.findMusic(it) }
        if (musicId != null && (music == null || music.status != MusicStatus.READY || music.audioPath == null)) {
            return@post call.fail("invalid_music")
        }
        val communityId = form.text("communityId").trim().ifBlank { null }
        val communityOnlyRaw = form.text("communityOnly").trim()
        val communityOnly = communityOnlyRaw.equals("true", true) || communityOnlyRaw == "1"
        val community = communityId?.let { services.repo.findCommunity(it) }
        if (communityId != null && community == null) return@post call.fail("invalid_community")
        if (communityOnly && community == null) return@post call.fail("invalid_community")
        val placeId = cleanPlaceId(form.text("placeId"))
        val locationId = cleanLocationId(form.text("locationId"))
        val customLocation = locationId?.let(services.repo::findUserLocation)
        if (locationId != null && (customLocation == null || placeId != null ||
                !customLocation.name.equals(location, ignoreCase = true))) {
            return@post call.fail("invalid_location")
        }
        location = customLocation?.name ?: location
        val lat = customLocation?.lat ?: parseLatitude(form.text("lat"))
        val lng = customLocation?.lng ?: parseLongitude(form.text("lng"))
        if ((lat == null) != (lng == null)) return@post call.fail("invalid_location")
        val checkInRaw = form.text("checkInMinutes").trim()
        val checkInMinutes = if (checkInRaw.isBlank()) {
            null
        } else {
            checkInRaw.toIntOrNull()?.takeIf { it in CheckIns.durationOptionsMinutes }
                ?: return@post call.fail("invalid_check_in")
        }
        if (checkInMinutes != null && (lat == null || lng == null)) return@post call.fail("invalid_check_in")
        val eventStartAt = parseEpoch(form.text("eventStartAt"))
        val eventEndAt = parseEpoch(form.text("eventEndAt"))
        val eventPrice = try {
            parseVnd(form.text("eventPrice"))
        } catch (_: TownException) {
            return@post call.fail("invalid_event_price")
        }
        val eventMinAttendees = form.text("eventMinAttendees").trim().takeIf(String::isNotBlank)?.toIntOrNull()
            ?: if (form.text("eventMinAttendees").isBlank()) null else return@post call.fail("invalid_event_attendees")
        val eventMaxAttendees = form.text("eventMaxAttendees").trim().takeIf(String::isNotBlank)?.toIntOrNull()
            ?: if (form.text("eventMaxAttendees").isBlank()) null else return@post call.fail("invalid_event_attendees")
        if (eventEndAt != null && eventStartAt == null) return@post call.fail("invalid_event")
        if (eventPrice != null && eventStartAt == null) return@post call.fail("invalid_event")
        if ((eventMinAttendees != null || eventMaxAttendees != null) && eventStartAt == null) return@post call.fail("invalid_event")
        if (eventMinAttendees != null && eventMinAttendees !in Limits.EVENT_ATTENDEES_MIN..Limits.EVENT_ATTENDEES_MAX) {
            return@post call.fail("invalid_event_attendees")
        }
        if (eventMaxAttendees != null && eventMaxAttendees !in Limits.EVENT_ATTENDEES_MIN..Limits.EVENT_ATTENDEES_MAX) {
            return@post call.fail("invalid_event_attendees")
        }
        if (eventMinAttendees != null && eventMaxAttendees != null && eventMaxAttendees < eventMinAttendees) {
            return@post call.fail("invalid_event_attendees")
        }
        if (eventStartAt != null && eventEndAt != null && eventEndAt < eventStartAt) return@post call.fail("invalid_event_end")
        val pollRaw = (0 until Limits.POLL_OPTIONS_MAX).map { form.text("pollOption$it") }
        val pollOptions = if (pollRaw.all { it.isBlank() }) {
            emptyList()
        } else {
            quest.saigon.PollNames.clean(pollRaw) ?: return@post call.fail("invalid_poll")
        }
        val askRaw = form.text("askQuestion").trim()
        val askQuestion = askRaw.equals("true", true) || askRaw == "1"
        val questionTitle = if (!askQuestion) {
            ""
        } else {
            quest.saigon.town.QuestionService.cleanTitle(form.text("questionTitle"))
                ?: return@post call.fail("invalid_question")
        }
        val addCtaRaw = form.text("addCta").trim()
        val addCta = addCtaRaw.equals("true", true) || addCtaRaw == "1"
        val cta = if (!addCta) {
            null
        } else {
            CallToAction.parse(
                form.text("ctaTitle"),
                form.text("ctaText"),
                form.text("ctaDestination"),
                form.text("ctaUrl"),
            ) ?: run {
                val dest = form.text("ctaDestination").trim().lowercase()
                val fail = if (dest == CallToAction.WEBSITE && CallToAction.cleanUrl(form.text("ctaUrl")) == null) {
                    "invalid_cta_url"
                } else {
                    "invalid_cta"
                }
                return@post call.fail(fail)
            }
        }
        if (cta?.destination == CallToAction.PRODUCT) {
            val product = services.repo.findProduct(cta.url)
            if (product == null || product.userId != user.id) return@post call.fail("invalid_cta")
        }
        val addOpenChat = form.text("addOpenChat").trim().let { it.equals("true", true) || it == "1" }
        val openChatNew = form.text("openChatNew").trim().let { it.equals("true", true) || it == "1" }
        val openChatIdInput = form.text("openChatId").trim().ifBlank { null }
        val openChatRequested = addOpenChat && (openChatNew || openChatIdInput != null)
        val openChatHours = if (!openChatRequested) {
            null
        } else {
            val rawHours = form.text("openChatHours").trim()
            val hours = if (rawHours.isBlank()) Limits.OPEN_CHAT_HOURS_DEFAULT else rawHours.toIntOrNull()
                ?: return@post call.fail("invalid_open_chat")
            if (hours !in Limits.OPEN_CHAT_HOURS_MIN..Limits.OPEN_CHAT_HOURS_MAX) {
                return@post call.fail("invalid_open_chat")
            }
            hours
        }
        val openChatRemaining = if (!openChatRequested || form.text("openChatRemaining").isBlank()) {
            null
        } else {
            val remaining = form.text("openChatRemaining").trim().toIntOrNull()
                ?: return@post call.fail("invalid_open_chat")
            if (remaining !in Limits.OPEN_CHAT_REMAINING_MIN..Limits.OPEN_CHAT_REMAINING_MAX) {
                return@post call.fail("invalid_open_chat")
            }
            remaining.toLong()
        }
        val selectedOpenChat = if (openChatRequested && !openChatNew) {
            val selected = openChatIdInput?.let(services.repo::findChat)
                ?: return@post call.fail("invalid_open_chat")
            if (selected.type != ChatType.GROUP || services.repo.findChatMember(selected.id, user.id) == null) {
                return@post call.fail("invalid_open_chat")
            }
            services.repo.chatSummary(selected.id, user.id) ?: return@post call.fail("invalid_open_chat")
        } else {
            null
        }
        val photos = form.files("photo")
        if (photos.size > Limits.PHOTOS_MAX) return@post call.fail("too_many_photos")
        val paths = mutableListOf<String>()
        for (photo in photos) {
            val jpeg = try {
                services.images.preparePostPhoto(photo)
            } catch (_: Exception) {
                return@post call.fail("invalid_photo")
            }
            paths += services.uploads.writePost(jpeg)
        }
        val openChat = if (!openChatRequested) {
            null
        } else if (openChatNew) {
            try {
                services.chats.createGroup(user, form.text("openChatName"))
            } catch (error: TownException) {
                return@post call.fail(error.code)
            }
        } else {
            selectedOpenChat
        }
        val createdAt = services.clock()
        val checkInUntilAt = checkInMinutes?.let { CheckIns.endAt(createdAt, it) }
        val post = services.repo.insertPost(
            PostRecord(
                id = "",
                userId = user.id,
                avatarId = avatar?.id,
                photoPath = paths.firstOrNull().orEmpty(),
                message = message,
                location = location,
                createdAt = createdAt,
                musicId = music?.id,
                extraPhotoPaths = paths.drop(1),
                communityId = community?.id,
                communityOnly = communityOnly,
                placeId = placeId,
                locationId = customLocation?.id,
                lat = lat,
                lng = lng,
                eventStartAt = eventStartAt,
                eventEndAt = eventEndAt,
                eventPrice = eventPrice,
                eventMinAttendees = eventMinAttendees,
                eventMaxAttendees = eventMaxAttendees,
                pollOptions = pollOptions,
                hasQuestion = askQuestion,
                questionTitle = questionTitle,
                ctaTitle = cta?.title.orEmpty(),
                ctaText = cta?.text.orEmpty(),
                ctaDestination = cta?.destination.orEmpty(),
                ctaUrl = cta?.url.orEmpty(),
                openChatId = openChat?.id,
                openChatName = openChat?.name.orEmpty(),
                openChatExpiresAt = openChatHours?.let { createdAt + it * 60L * 60 * 1000 },
                openChatRemaining = openChatRemaining,
                checkInUntilAt = checkInUntilAt,
            ),
        )
        if (paths.isEmpty()) services.postPhotos.enqueuePhoto(post)
        if (eventStartAt != null) services.repo.joinEvent(post.id, user.id, services.clock())
        if (community != null) services.repo.joinCommunity(community.id, user.id, services.clock())
        if (firstComment == null) {
            FriendNotifications.notifyFollowers(
                repo = services.repo,
                hub = services.hub,
                pusher = services.pusher,
                clock = services.clock,
                actor = user,
                type = if (checkInUntilAt != null) quest.saigon.town.NotificationType.FRIEND_CHECK_IN
                else quest.saigon.town.NotificationType.FRIEND_POST_SHARED,
                postId = post.id,
                preview = checkInUntilAt?.let(::formatCheckInTime) ?: post.message.take(80),
                contextName = post.communityId?.let(services.repo::findCommunity)?.name
                    ?: post.location,
            )
        }
        if (firstComment != null) services.comments.add(user, post.id, firstComment, null)
        services.replies.enqueue(post.id, message)
        call.respondJson(
            postPayload(
                services.repo.feedItem(post.id, user.id) ?: FeedItem(
                    id = post.id,
                    authorId = user.id,
                    authorName = user.name,
                    authorPhotoPath = user.profilePhotoPath,
                    message = post.message,
                    location = post.location,
                    photoPath = post.photoPath,
                    avatarPath = avatar?.imagePath,
                    authorLocation = user.location,
                    authorIntro = user.intro,
                    createdAt = post.createdAt,
                    musicName = music?.name,
                    musicPath = music?.audioPath,
                    extraPhotoPaths = post.extraPhotoPaths,
                    communityId = community?.id,
                    communityName = community?.name,
                    communityEmoji = community?.emoji,
                    communityOnly = communityOnly,
                    placeId = post.placeId,
                    lat = post.lat,
                    lng = post.lng,
                    eventStartAt = post.eventStartAt,
                    eventEndAt = post.eventEndAt,
                    eventPrice = post.eventPrice,
                    eventMinAttendees = post.eventMinAttendees,
                    eventMaxAttendees = post.eventMaxAttendees,
                    attendeeCount = 1,
                    joined = true,
                    pollOptions = pollOptions.mapIndexed { index, text ->
                        quest.saigon.town.PollOptionView(index, text)
                    },
                    hasQuestion = askQuestion,
                    questionTitle = questionTitle,
                    ctaTitle = cta?.title.orEmpty(),
                    ctaText = cta?.text.orEmpty(),
                    ctaDestination = cta?.destination.orEmpty(),
                    ctaUrl = cta?.url.orEmpty(),
                    openChatId = openChat?.id,
                    openChatName = openChat?.name.orEmpty(),
                    openChatExpiresAt = post.openChatExpiresAt,
                    openChatRemaining = openChatRemaining,
                    openChatJoined = openChat != null,
                    authorZaloUrl = if (cta?.destination == CallToAction.ZALO) {
                        PhoneNumbers.zaloUrl(user.phone)
                    } else {
                        null
                    },
                ),
            ),
            HttpStatusCode.Created,
        )
    }

    get("/posts/search") {
        val query = call.request.queryParameters["q"].orEmpty().trim()
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 48) ?: 24
        val viewer = call.user(services)
        val page = services.repo.searchPosts(query, call.request.queryParameters["cursor"], limit, viewer?.id)
        call.respondJson(
            mapOf(
                "posts" to page.items.map(::postPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/posts/{id}") {
        val viewer = call.user(services)
        val item = services.repo.feedItem(call.parameters["id"].orEmpty(), viewer?.id) ?: return@get call.fail("not_found")
        call.respondJson(postPayload(item))
    }

    post("/posts/{id}/join") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val item = try {
            services.events.join(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(postPayload(item))
    }

    post("/posts/{id}/open-chat") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val postId = call.parameters["id"].orEmpty()
        val chat = try {
            services.chats.joinOpenChat(user, postId)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(
            ChatService.chatPayload(chat) + mapOf(
                "openChatRemaining" to services.repo.findPost(postId)?.openChatRemaining,
            ),
        )
    }

    post("/posts/{id}/leave") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val item = try {
            services.events.leave(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(postPayload(item))
    }

    post("/posts/{id}/poll/{index}") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val index = call.parameters["index"]?.toIntOrNull() ?: return@post call.fail("invalid_poll")
        val item = try {
            services.polls.vote(user, call.parameters["id"].orEmpty(), index)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(postPayload(item))
    }

    get("/posts/{id}/voters") {
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        if (post.pollOptions.isEmpty()) return@get call.fail("not_found")
        val viewer = call.user(services)
        val options = services.repo.pollOptions(post.id, viewer?.id, 200)
        call.respondJson(mapOf("options" to options.map { pollOptionPayload(it, includePhone = false) }))
    }

    post("/posts/{id}/answers") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val item = try {
            services.questions.answer(user, call.parameters["id"].orEmpty(), Jsons.text(body, "text"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(postPayload(item))
    }

    get("/posts/{id}/answers") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val answers = try {
            services.questions.answers(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("answers" to answers.map(::questionAnswerPayload)))
    }

    get("/posts/{id}/attendees") {
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        if (post.eventStartAt == null) return@get call.fail("not_found")
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 30
        val page = services.repo.attendees(post.id, call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "attendees" to page.items.map { attendeePayload(it, includePhone = viewer != null) },
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/events/summary") {
        val today = SaigonDays.dayKey(services.clock())
        val todayStart = SaigonDays.startMillis(today)
        val tomorrowStart = todayStart + SaigonDays.DAY_MILLIS
        val tomorrowEnd = tomorrowStart + SaigonDays.DAY_MILLIS
        val weekEnd = todayStart + SaigonDays.SUMMARY_DAYS * SaigonDays.DAY_MILLIS
        val counts = services.repo.eventCounts(todayStart, tomorrowStart, tomorrowEnd, weekEnd)
        call.respondJson(mapOf("today" to counts.today, "tomorrow" to counts.tomorrow, "week" to counts.week))
    }

    get("/events") {
        val viewer = call.user(services)
        val query = call.request.queryParameters["q"].orEmpty().trim()
        val todayStart = SaigonDays.startMillis(SaigonDays.dayKey(services.clock()))
        val events = services.repo.upcomingEvents(todayStart, viewer?.id, 100, query)
        val people = services.repo.people(call.request.queryParameters["cursor"], 40, viewer?.id, query)
        val locations = if (query.isBlank()) {
            val activityFlags = services.repo.activityLocationFlags()
            (
                services.repo.userLocations().map { location ->
                    PlaceSuggestion(
                        name = location.name,
                        lat = location.lat,
                        lng = location.lng,
                        photoPath = services.repo.latestPostPhotoAtPlace(location.name, null, viewer?.id, location.id),
                        postCount = services.repo.countPostsAtPlace(location.name, null, viewer?.id, location.id),
                        id = location.id,
                        custom = true,
                        hasActivities = location.id in activityFlags.locationIds,
                        activityCount = activityFlags.locationActivities[location.id]?.count ?: 0,
                        activityEmojis = activityFlags.locationActivities[location.id]?.emojis.orEmpty(),
                    )
                } + services.repo.postedGooglePlaces(viewer?.id).map { place ->
                    val activitySummary = place.placeId?.let(activityFlags.placeActivities::get)
                    place.copy(
                        postCount = services.repo.countPostsAtPlace(place.name, place.placeId, viewer?.id),
                        hasActivities = activitySummary != null,
                        activityCount = activitySummary?.count ?: 0,
                        activityEmojis = activitySummary?.emojis.orEmpty(),
                    )
                }
            )
        } else {
            emptyList()
        }
        call.respondJson(
            mapOf(
                "events" to events.map(::postPayload),
                "locations" to locations.map(::placePayload),
                "people" to people.items.map { memberPayload(it, includeLatestPost = true) },
                "nextPeopleCursor" to people.nextCursor,
            ),
        )
    }

    get("/activities") {
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 30
        val (items, next) = try {
            services.activities.list(
                viewer?.id,
                call.request.queryParameters["name"],
                call.request.queryParameters["placeId"],
                call.request.queryParameters["locationId"],
                call.request.queryParameters["cursor"],
                limit,
                call.request.queryParameters["q"].orEmpty().trim(),
            )
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("activities" to items.map(::activityPayload), "nextCursor" to next))
    }

    get("/activities/{id}") {
        val viewer = call.user(services)
        val view = try {
            services.activities.get(call.parameters["id"].orEmpty(), viewer?.id)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(activityPayload(view))
    }

    get("/activities/{id}/updates") {
        val activityId = call.parameters["id"].orEmpty()
        val page = try {
            services.updates.list(UpdateTargetType.ACTIVITY, activityId)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("updates" to page.items.map(::updatePayload)))
    }

    post("/activities/{id}/updates") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val body = Jsons.parse(call.receiveText())
        val item = try {
            services.updates.add(
                user,
                UpdateTargetType.ACTIVITY,
                call.parameters["id"].orEmpty(),
                Jsons.text(body, "text"),
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(updatePayload(item), HttpStatusCode.Created)
    }

    get("/activities/{id}/photos") {
        val activityId = call.parameters["id"].orEmpty()
        if (services.repo.findActivity(activityId) == null) return@get call.fail("not_found")
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, Limits.PHOTOS_MAX)
            ?: Limits.PHOTOS_MAX
        val photos = services.repo.userPhotosForActivity(activityId, limit)
        val isAdmin = viewer != null && services.repo.findAdmin(viewer.id) != null
        call.respondJson(mapOf("photos" to photos.map { userPhotoPayload(it, viewer, isAdmin) }))
    }

    post("/activities/{id}/photos") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val activityId = call.parameters["id"].orEmpty()
        if (services.repo.findActivity(activityId) == null) return@post call.fail("not_found")
        val form = try {
            call.formParts()
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        val photos = try {
            storeUserPhotos(services, user.id, form.files("photos"), activityId = activityId)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("photos" to photos.map { userPhotoPayload(it, user, isAdmin = false) }), HttpStatusCode.Created)
    }

    delete("/activities/{id}/photos/{photoId}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        if (user.paused) return@delete call.fail("account_paused")
        val activityId = call.parameters["id"].orEmpty()
        if (services.repo.findActivity(activityId) == null) return@delete call.fail("not_found")
        val photo = services.repo.findUserPhoto(call.parameters["photoId"].orEmpty())
            ?.takeIf { it.activityId == activityId }
            ?: return@delete call.fail("not_found")
        if (photo.userId != user.id && services.repo.findAdmin(user.id) == null) {
            return@delete call.fail("forbidden")
        }
        val removed = services.repo.deleteUserPhoto(photo.id) ?: return@delete call.fail("not_found")
        services.uploads.delete(removed.photoPath)
        call.respondJson(mapOf("ok" to true))
    }

    post("/activities") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val view = try {
            services.activities.create(
                actor = user,
                emoji = Jsons.text(body, "emoji"),
                name = Jsons.text(body, "name"),
                description = Jsons.text(body, "description"),
                locationName = Jsons.text(body, "locationName"),
                locationId = Jsons.text(body, "locationId").ifBlank { null },
                placeId = Jsons.text(body, "placeId").ifBlank { null },
                lat = jsonDouble(body, "lat"),
                lng = jsonDouble(body, "lng"),
                hostUserId = Jsons.text(body, "hostUserId").ifBlank { null },
                schedule = parseActivitySchedule(body),
                interested = jsonBool(body, "interested", true),
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(activityPayload(view), HttpStatusCode.Created)
    }

    patch("/activities/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val view = try {
            services.activities.update(
                actor = user,
                id = call.parameters["id"].orEmpty(),
                emoji = Jsons.text(body, "emoji"),
                name = Jsons.text(body, "name"),
                description = Jsons.text(body, "description"),
                hostUserId = Jsons.text(body, "hostUserId").ifBlank { null },
                schedule = parseActivitySchedule(body),
                translationOverrides = parseActivityTranslations(body),
            )
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(activityPayload(view))
    }

    delete("/activities/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.activities.delete(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    post("/activities/{id}/join") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val view = try {
            services.activities.interest(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(activityPayload(view))
    }

    post("/activities/{id}/leave") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val view = try {
            services.activities.uninterest(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(activityPayload(view))
    }

    post("/activities/{id}/chat") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val chat = try {
            services.activities.startChat(user, call.parameters["id"].orEmpty(), parseUserIds(body))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat), HttpStatusCode.Created)
    }

    post("/activities/emoji") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val name = Jsons.text(Jsons.parse(call.receiveText()), "name").trim()
        if (name.isEmpty() || name.length > Limits.ACTIVITY_NAME_MAX) return@post call.fail("invalid_activity_name")
        val emoji = try {
            services.communities.suggestEmoji(user.id, name)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("emoji" to emoji))
    }

    get("/things") {
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: Limits.THING_PAGE_SIZE
        val topicIds = call.request.queryParameters["topics"].orEmpty()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val popularFirst = call.request.queryParameters["popular"] != "false"
        val (items, next) = try {
            services.things.list(viewer?.id, topicIds, popularFirst, call.request.queryParameters["cursor"], limit)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("things" to items.map(::thingPayload), "nextCursor" to next))
    }

    post("/things") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val view = try {
            services.things.create(
                actor = user,
                text = Jsons.text(body, "text"),
                topicId = Jsons.text(body, "topicId").ifBlank { null },
                topicName = Jsons.text(body, "topicName").ifBlank { null },
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(thingPayload(view), HttpStatusCode.Created)
    }

    get("/things/{id}") {
        val viewer = call.user(services)
        val view = try {
            services.things.get(call.parameters["id"].orEmpty(), viewer?.id)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(thingPayload(view))
    }

    delete("/things/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.things.delete(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    post("/things/{id}/interest") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val view = try {
            services.things.interest(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(thingPayload(view))
    }

    delete("/things/{id}/interest") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val view = try {
            services.things.uninterest(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(thingPayload(view))
    }

    get("/things/{id}/interested") {
        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: Limits.THING_SHEET_INTERESTED_LIMIT
        val page = try {
            services.things.interested(call.parameters["id"].orEmpty(), call.request.queryParameters["cursor"], limit)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(
            mapOf(
                "people" to page.items.map { attendeePayload(it, includePhone = false) },
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    post("/things/{id}/photos") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val form = try {
            call.formParts()
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        val photo = form.file("photo") ?: form.files("photos").firstOrNull()
            ?: return@post call.fail("invalid_photo")
        val view = try {
            services.things.setPhoto(user, call.parameters["id"].orEmpty(), photo)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(thingPayload(view), HttpStatusCode.Created)
    }

    get("/me/things") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: Limits.THING_PAGE_SIZE
        val (items, next) = services.things.mine(user, call.request.queryParameters["cursor"], limit)
        call.respondJson(mapOf("things" to items.map(::thingPayload), "nextCursor" to next))
    }

    get("/me/interests") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: Limits.THING_PAGE_SIZE
        val (items, next) = services.things.interestedByUser(
            user.id,
            user.id,
            call.request.queryParameters["cursor"],
            limit,
        )
        call.respondJson(mapOf("things" to items.map(::thingPayload), "nextCursor" to next))
    }

    get("/topics") {
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 30
        call.respondJson(mapOf("topics" to services.things.topics(limit).map(::topicPayload)))
    }

    post("/things/{id}/proposals") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val view = try {
            services.proposals.propose(user, call.parameters["id"].orEmpty(), Jsons.text(body, "note"), parseUserIds(body))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(proposalPayload(view), HttpStatusCode.Created)
    }

    get("/me/proposals") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 20
        val views = when (call.request.queryParameters["box"].orEmpty()) {
            "outgoing" -> services.proposals.outgoing(user, limit)
            "plans" -> services.proposals.plans(user, limit)
            else -> services.proposals.incoming(user, limit)
        }
        call.respondJson(mapOf("proposals" to views.map(::proposalPayload)))
    }

    post("/proposals/{id}/accept") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val view = try {
            services.proposals.accept(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(proposalPayload(view))
    }

    post("/proposals/{id}/decline") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val view = try {
            services.proposals.decline(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(proposalPayload(view))
    }

    post("/proposals/{id}/cancel") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val view = try {
            services.proposals.cancel(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(proposalPayload(view))
    }

    get("/places") {
        val viewer = call.user(services) ?: return@get call.fail("unauthorized")
        val query = call.request.queryParameters["q"].orEmpty()
        val communityId = call.request.queryParameters["communityId"]?.trim()?.ifBlank { null }
        val recent = services.repo.recentPlaces(communityId, 8).map { place ->
            place.copy(postCount = services.repo.countPostsAtPlace(place.name, place.placeId, viewer.id, place.id.takeIf { place.custom }))
        }
        val google = if (query.trim().length >= 2) {
            services.places.search(query).map { place ->
                val postPhoto = services.repo.latestPostPhotoAtPlace(place.name, place.placeId, viewer.id)
                val enriched = if (!postPhoto.isNullOrBlank()) {
                    place.copy(photoPath = postPhoto)
                } else {
                    val details = place.placeId?.let(services.places::details)
                    place.copy(
                        lat = place.lat ?: details?.lat,
                        lng = place.lng ?: details?.lng,
                        googlePhotoName = details?.googlePhotoName ?: place.googlePhotoName,
                        category = details?.category ?: place.category,
                    )
                }
                enriched.copy(postCount = services.repo.countPostsAtPlace(place.name, place.placeId, viewer.id))
            }
        } else {
            emptyList()
        }
        val custom = if (query.trim().length >= 2) {
            services.repo.searchUserLocations(query.trim(), 50).map { location ->
                val postPhoto = services.repo.latestPostPhotoAtPlace(location.name, null, viewer.id, location.id)
                PlaceSuggestion(
                    name = location.name,
                    lat = location.lat,
                    lng = location.lng,
                    photoPath = postPhoto,
                    postCount = services.repo.countPostsAtPlace(location.name, null, viewer.id, location.id),
                    id = location.id,
                    custom = true,
                )
            }
        } else {
            emptyList()
        }
        call.respondJson(
            mapOf(
                "recent" to recent.map(::placePayload),
                "places" to (google + custom).map(::placePayload),
            ),
        )
    }

    post("/places") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val body = Jsons.parse(call.receiveText())
        val name = cleanUserLocationName(Jsons.text(body, "name"))
            ?: return@post call.fail("invalid_location")
        val lat = parseLatitude(Jsons.text(body, "lat")) ?: return@post call.fail("invalid_location")
        val lng = parseLongitude(Jsons.text(body, "lng")) ?: return@post call.fail("invalid_location")
        val location = services.repo.insertUserLocation(name, lat, lng, user.id, services.clock())
        FriendNotifications.notifyFollowers(
            repo = services.repo, hub = services.hub, pusher = services.pusher, clock = services.clock, actor = user,
            type = quest.saigon.town.NotificationType.FRIEND_LOCATION_ADDED,
            postId = location.id,
            preview = location.name,
            contextName = location.name,
        )
        call.respondJson(
            placePayload(
                PlaceSuggestion(
                    name = location.name,
                    lat = location.lat,
                    lng = location.lng,
                    id = location.id,
                    custom = true,
                ),
            ),
            HttpStatusCode.Created,
        )
    }

    get("/places/details") {
        call.user(services) ?: return@get call.fail("unauthorized")
        val placeId = call.request.queryParameters["id"].orEmpty()
        val details = services.places.details(placeId) ?: return@get call.fail("not_found")
        call.respondJson(placePayload(details))
    }

    get("/places/photo") {
        call.user(services) ?: return@get call.fail("unauthorized")
        val photoName = call.request.queryParameters["name"].orEmpty()
        if (!isGooglePlacePhotoName(photoName)) {
            return@get call.respondText("", status = HttpStatusCode.BadRequest)
        }
        val photo = services.places.photo(photoName) ?: return@get call.fail("not_found")
        call.response.headers.append(HttpHeaders.CacheControl, "private, max-age=86400")
        call.respondBytes(photo, ContentType.Image.JPEG)
    }

    get("/places/description") {
        val name = call.request.queryParameters["name"]?.trim().orEmpty()
        if (name.isEmpty() || name.length > Limits.LOCATION_MAX) return@get call.fail("invalid_location")
        val rawPlaceId = call.request.queryParameters["placeId"].orEmpty()
        val rawLocationId = call.request.queryParameters["locationId"].orEmpty()
        val placeId = cleanPlaceId(rawPlaceId)
        val locationId = cleanLocationId(rawLocationId)
        if ((rawPlaceId.isNotBlank() && placeId == null) || (rawLocationId.isNotBlank() && locationId == null)) {
            return@get call.fail("invalid_location")
        }
        val description = services.repo.locationDescriptionAtLocation(name, placeId, locationId)?.description.orEmpty()
        call.respondJson(mapOf("description" to description))
    }

    patch("/places/description") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        if (user.paused) return@patch call.fail("account_paused")
        val body = Jsons.parse(call.receiveText())
        val name = Jsons.text(body, "name").trim()
        if (name.isEmpty() || name.length > Limits.LOCATION_MAX) return@patch call.fail("invalid_location")
        val rawPlaceId = Jsons.text(body, "placeId")
        val rawLocationId = Jsons.text(body, "locationId")
        val placeId = cleanPlaceId(rawPlaceId)
        val locationId = cleanLocationId(rawLocationId)
        if ((rawPlaceId.isNotBlank() && placeId == null) || (rawLocationId.isNotBlank() && locationId == null)) {
            return@patch call.fail("invalid_location")
        }
        val description = cleanLocationDescription(Jsons.text(body, "description"))
            ?: return@patch call.fail("invalid_description")
        val updated = services.repo.upsertLocationDescription(
            LocationDescriptionRecord(
                id = "",
                locationName = name,
                description = description,
                placeId = placeId,
                locationId = locationId,
            ),
        )
        call.respondJson(mapOf("description" to updated.description))
    }

    get("/places/photos") {
        val name = call.request.queryParameters["name"]?.trim().orEmpty()
        if (name.isEmpty() || name.length > Limits.LOCATION_MAX) return@get call.fail("invalid_location")
        val placeId = cleanPlaceId(call.request.queryParameters["placeId"].orEmpty())
        val locationId = cleanLocationId(call.request.queryParameters["locationId"].orEmpty())
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, Limits.PHOTOS_MAX)
            ?: Limits.PHOTOS_MAX
        val viewer = call.user(services)
        val photos = services.repo.userPhotosAtLocation(name, placeId, locationId, limit)
        val isAdmin = viewer != null && services.repo.findAdmin(viewer.id) != null
        call.respondJson(mapOf("photos" to photos.map { userPhotoPayload(it, viewer, isAdmin) }))
    }

    post("/places/photos") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val form = try {
            call.formParts()
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        val name = cleanUserLocationName(form.text("name")) ?: return@post call.fail("invalid_location")
        val rawPlaceId = form.text("placeId")
        val rawLocationId = form.text("locationId")
        val placeId = cleanPlaceId(rawPlaceId)
        val locationId = cleanLocationId(rawLocationId)
        if ((rawPlaceId.isNotBlank() && placeId == null) || (rawLocationId.isNotBlank() && locationId == null)) {
            return@post call.fail("invalid_location")
        }
        val photos = try {
            storeUserPhotos(
                services,
                user.id,
                form.files("photos"),
                locationName = name,
                placeId = placeId,
                locationId = locationId,
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("photos" to photos.map { userPhotoPayload(it, user, isAdmin = false) }), HttpStatusCode.Created)
    }

    delete("/places/photos/{photoId}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        if (user.paused) return@delete call.fail("account_paused")
        val photo = services.repo.findUserPhoto(call.parameters["photoId"].orEmpty())
            ?.takeIf { it.activityId == null }
            ?: return@delete call.fail("not_found")
        if (photo.userId != user.id && services.repo.findAdmin(user.id) == null) {
            return@delete call.fail("forbidden")
        }
        val removed = services.repo.deleteUserPhoto(photo.id) ?: return@delete call.fail("not_found")
        services.uploads.delete(removed.photoPath)
        call.respondJson(mapOf("ok" to true))
    }

    get("/places/{id}") {
        val viewer = call.user(services)
        val place = services.repo.findPlace(call.parameters["id"].orEmpty(), viewer?.id)
            ?: return@get call.fail("not_found")
        call.respondJson(placePayload(place))
    }

    get("/places/posts") {
        val name = call.request.queryParameters["name"]?.trim().orEmpty()
        if (name.isEmpty() || name.length > Limits.LOCATION_MAX) return@get call.fail("invalid_location")
        val placeId = cleanPlaceId(call.request.queryParameters["placeId"].orEmpty())
        val locationId = cleanLocationId(call.request.queryParameters["locationId"].orEmpty())
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 48) ?: 24
        val viewer = call.user(services)
        val page = services.repo.postsAtPlace(
            name,
            placeId,
            call.request.queryParameters["cursor"],
            limit,
            viewer?.id,
            locationId,
        )
        call.respondJson(
            mapOf(
                "posts" to page.items.map(::postPayload),
                "nextCursor" to page.nextCursor,
                "count" to services.repo.countPostsAtPlace(name, placeId, viewer?.id, locationId),
            ),
        )
    }

    get("/places/updates") {
        val name = call.request.queryParameters["name"]?.trim().orEmpty()
        if (name.isEmpty() || name.length > Limits.LOCATION_MAX) return@get call.fail("invalid_location")
        val placeId = cleanPlaceId(call.request.queryParameters["placeId"].orEmpty())
        val locationId = cleanLocationId(call.request.queryParameters["locationId"].orEmpty())
        val targetKey = locationIdentityKey(name, placeId, locationId)
        val page = try {
            services.updates.list(UpdateTargetType.LOCATION, targetKey)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("updates" to page.items.map(::updatePayload)))
    }

    post("/places/updates") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val body = Jsons.parse(call.receiveText())
        val item = try {
            services.updates.addLocation(
                user,
                call.request.queryParameters["name"].orEmpty(),
                cleanPlaceId(call.request.queryParameters["placeId"].orEmpty()),
                cleanLocationId(call.request.queryParameters["locationId"].orEmpty()),
                Jsons.text(body, "text"),
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(updatePayload(item), HttpStatusCode.Created)
    }

    get("/posts/{id}/comments") {
        val postId = call.parameters["id"].orEmpty()
        services.repo.findPost(postId) ?: return@get call.fail("not_found")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, Limits.COMMENT_PAGE_SIZE)
            ?: Limits.COMMENT_PAGE_SIZE
        val page = services.repo.commentsForPost(postId, call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "comments" to page.items.map(::commentPayload),
                "nextCursor" to page.nextCursor,
                "total" to page.total,
            ),
        )
    }

    post("/posts/{id}/comments") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val item = try {
            services.comments.add(
                user,
                call.parameters["id"].orEmpty(),
                Jsons.text(body, "text"),
                Jsons.text(body, "replyToId").ifBlank { null },
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(commentPayload(item), HttpStatusCode.Created)
    }

    delete("/posts/{id}/comments/{commentId}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.comments.remove(user, call.parameters["id"].orEmpty(), call.parameters["commentId"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/users/{id}/photo") {
        val user = services.repo.findUser(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val path = user.profilePhotoPath ?: return@get call.fail("not_found")
        val file = services.uploads.resolve(path) ?: return@get call.fail("not_found")
        call.response.headers.append("Cache-Control", "public, max-age=300")
        call.respondBytes(file.readBytes(), ContentType.Image.JPEG)
    }

    get("/notifications") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 50
        val page = services.repo.notificationsFor(user.id, call.request.queryParameters["cursor"], limit)
        val now = services.clock()
        call.respondJson(
            mapOf(
                "notifications" to page.items.map { CommentService.notificationPayload(it, services.repo, now) },
                "nextCursor" to page.nextCursor,
                "unreadCount" to page.unreadCount,
            ),
        )
    }

    post("/notifications/read-all") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val unread = services.repo.markAllNotificationsRead(user.id, services.clock())
        call.respondJson(mapOf("ok" to true, "unreadCount" to unread))
    }

    post("/notifications/{id}/read") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val notification = services.repo.findNotification(call.parameters["id"].orEmpty())
            ?: return@post call.fail("not_found")
        if (notification.userId != user.id) return@post call.fail("not_found")
        val updated = services.repo.markNotificationRead(notification.id, services.clock()) ?: notification
        call.respondJson(CommentService.notificationPayload(updated, services.repo, services.clock()))
    }

    get("/notifications/stream") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.response.cacheControl(CacheControl.NoCache(null))
        call.response.headers.append(HttpHeaders.Connection, "keep-alive")
        call.response.headers.append("X-Accel-Buffering", "no")
        val queue = java.util.concurrent.LinkedBlockingQueue<String>()
        val cancel = services.hub.subscribe(user.id) { json -> queue.offer(json) }
        try {
            call.respondBytesWriter(contentType = ContentType.parse("text/event-stream")) {
                writeStringUtf8("event: ready\ndata: {}\n\n")
                flush()
                var idle = 0
                while (!isClosedForWrite) {
                    val event = queue.poll()
                    if (event != null) {
                        idle = 0
                        writeStringUtf8("data: $event\n\n")
                        flush()
                    } else {
                        delay(400)
                        idle += 400
                        if (idle >= 15_000) {
                            writeStringUtf8(": ping\n\n")
                            flush()
                            idle = 0
                        }
                    }
                }
            }
        } finally {
            cancel()
        }
    }

    get("/push/vapid") {
        call.user(services) ?: return@get call.fail("unauthorized")
        val key = services.config.vapidPublicKey?.takeIf { services.config.webPushConfigured }
            ?: return@get call.fail("unavailable")
        call.respondJson(mapOf("publicKey" to key))
    }

    post("/push/subscribe") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (!services.config.webPushConfigured) return@post call.fail("unavailable")
        val body = Jsons.parse(call.receiveText())
        val endpoint = cleanPushEndpoint(Jsons.text(body, "endpoint")) ?: return@post call.fail("invalid_push")
        val p256dh = cleanPushKey(Jsons.text(body.path("keys"), "p256dh").ifBlank { Jsons.text(body, "p256dh") })
            ?: return@post call.fail("invalid_push")
        val auth = cleanPushKey(Jsons.text(body.path("keys"), "auth").ifBlank { Jsons.text(body, "auth") })
            ?: return@post call.fail("invalid_push")
        val language = if (resolveLanguage(Jsons.text(body, "language"), user.language) == Language.VI) "vi" else "en"
        services.repo.upsertPushSubscription(
            PushSubscriptionRecord(
                endpoint = endpoint,
                userId = user.id,
                p256dh = p256dh,
                auth = auth,
                language = language,
                createdAt = services.clock(),
            ),
        )
        call.respondJson(mapOf("ok" to true))
    }

    delete("/push/subscribe") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val endpoint = cleanPushEndpoint(Jsons.text(Jsons.parse(call.receiveText()), "endpoint"))
            ?: return@delete call.fail("invalid_push")
        services.repo.deletePushSubscription(user.id, endpoint)
        call.respondJson(mapOf("ok" to true))
    }

    post("/push/fcm") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val token = cleanFcmToken(Jsons.text(body, "token")) ?: return@post call.fail("invalid_push")
        val language = if (resolveLanguage(Jsons.text(body, "language"), user.language) == Language.VI) "vi" else "en"
        services.repo.upsertFcmToken(
            FcmTokenRecord(
                token = token,
                userId = user.id,
                language = language,
                createdAt = services.clock(),
            ),
        )
        call.markAndroidLaunchIfNeeded(services, user)
        call.respondJson(mapOf("ok" to true))
    }

    delete("/push/fcm") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val token = cleanFcmToken(Jsons.text(Jsons.parse(call.receiveText()), "token"))
            ?: return@delete call.fail("invalid_push")
        services.repo.deleteFcmToken(user.id, token)
        call.respondJson(mapOf("ok" to true))
    }

    get("/posts/{id}/author-photo") {
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val author = services.repo.findUser(post.userId) ?: return@get call.fail("not_found")
        val path = author.profilePhotoPath ?: return@get call.fail("not_found")
        val file = services.uploads.resolve(path) ?: return@get call.fail("not_found")
        call.response.headers.append("Cache-Control", "public, max-age=300")
        call.respondBytes(file.readBytes(), ContentType.Image.JPEG)
    }

    post("/posts/{id}/view") {
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@post call.fail("not_found")
        val viewer = call.user(services)
        if (viewer?.id != post.userId) {
            val ip = clientIp(call, services.config.trustProxy)
            if (services.viewLimiter.allow("$ip:${post.id}")) {
                services.repo.recordView(post.id)
                services.repo.recordDailyEvent("postViews", services.clock())
            }
        }
        call.respondJson(mapOf("ok" to true))
    }

    post("/posts/{id}/contact") {
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@post call.fail("not_found")
        val author = services.repo.findUser(post.userId) ?: return@post call.fail("not_found")
        val actor = call.user(services)
        if (actor?.id != post.userId) {
            val ip = clientIp(call, services.config.trustProxy)
            if (!services.contactLimiter.allow(ip)) return@post call.fail("rate_limited")
            services.repo.recordReplyClick(post.id)
            services.repo.recordDailyEvent("replyClicks", services.clock())
        }
        call.respondJson(mapOf("zaloUrl" to PhoneNumbers.zaloUrl(author.phone)))
    }

    post("/posts/{id}/share") {
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@post call.fail("not_found")
        val actor = call.user(services)
        if (actor?.id != post.userId) {
            services.repo.recordShareClick(post.id)
            services.repo.recordDailyEvent("shareClicks", services.clock())
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/communities") {
        val user = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 30
        val items = services.repo.searchCommunities(call.request.queryParameters["q"].orEmpty(), user?.id, limit)
        call.respondJson(mapOf("communities" to items.map { communityPayload(it.community, it.joined, it.latestPosts, it.members) }))
    }

    post("/communities/suggest") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val text = Jsons.text(Jsons.parse(call.receiveText()), "text").trim()
        if (text.length !in 1..Limits.MESSAGE_MAX) return@post call.fail("invalid_message")
        val suggestion = try {
            services.communities.suggest(user.id, text)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        val match = services.repo.findCommunityBySlug(quest.saigon.town.CommunityNames.slug(suggestion.name))
        call.respondJson(
            mapOf(
                "emoji" to suggestion.emoji,
                "name" to suggestion.name,
                "communityId" to match?.id,
            ),
        )
    }

    post("/communities/emoji") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val name = Jsons.text(Jsons.parse(call.receiveText()), "name").trim()
        if (quest.saigon.town.CommunityNames.clean(name) == null) return@post call.fail("invalid_community")
        val emoji = try {
            services.communities.suggestEmoji(user.id, name)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("emoji" to emoji))
    }

    post("/communities") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val opened = try {
            services.communities.open(user, Jsons.text(body, "name"), Jsons.text(body, "emoji"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(
            communityPayload(opened.community, true),
            if (opened.created) HttpStatusCode.Created else HttpStatusCode.OK,
        )
    }

    get("/communities/{id}") {
        val community = services.repo.findCommunity(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val user = call.user(services)
        call.respondJson(communityPayload(community, user != null && services.repo.isMember(community.id, user.id)))
    }

    patch("/communities/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val community = services.repo.findCommunity(call.parameters["id"].orEmpty()) ?: return@patch call.fail("not_found")
        if (!services.repo.isMember(community.id, user.id)) return@patch call.fail("forbidden")
        val description = cleanDescription(Jsons.text(Jsons.parse(call.receiveText()), "description"))
            ?: return@patch call.fail("invalid_description")
        val updated = services.repo.updateCommunityDescription(community.id, description) ?: return@patch call.fail("not_found")
        call.respondJson(communityPayload(updated, true))
    }

    post("/communities/{id}/join") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val community = services.repo.findCommunity(call.parameters["id"].orEmpty()) ?: return@post call.fail("not_found")
        val fresh = try {
            services.communities.join(user, community.id)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(communityPayload(fresh, true))
    }

    post("/communities/{id}/leave") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val community = services.repo.findCommunity(call.parameters["id"].orEmpty()) ?: return@post call.fail("not_found")
        services.repo.leaveCommunity(community.id, user.id)
        val fresh = services.repo.findCommunity(community.id) ?: community
        call.respondJson(communityPayload(fresh, false))
    }

    get("/communities/{id}/members") {
        val id = call.parameters["id"].orEmpty()
        services.repo.findCommunity(id) ?: return@get call.fail("not_found")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 30
        val page = services.repo.members(id, call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "members" to page.items.map(::memberPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/communities/{id}/posts") {
        val id = call.parameters["id"].orEmpty()
        services.repo.findCommunity(id) ?: return@get call.fail("not_found")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 20) ?: Limits.FEED_PAGE_SIZE
        val viewer = call.user(services)
        val page = services.repo.communityFeed(id, call.request.queryParameters["cursor"], limit, viewer?.id)
        call.respondJson(
            mapOf(
                "posts" to page.items.map(::postPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    get("/me/communities") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.respondJson(
            mapOf(
                "communities" to services.repo.communitiesForUser(user.id).map { communityPayload(it, true) },
            ),
        )
    }

    get("/users/{id}/communities") {
        val user = services.repo.findUser(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val viewer = call.user(services)
        call.respondJson(
            mapOf(
                "communities" to services.repo.communitiesForUser(user.id).map { community ->
                    communityPayload(community, viewer != null && services.repo.isMember(community.id, viewer.id))
                },
            ),
        )
    }

    get("/users/{id}/shared-rooms") {
        val user = services.repo.findUser(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val viewer = call.user(services)
        val rooms = if (viewer == null || viewer.id == user.id) {
            emptyList()
        } else {
            services.rooms.shared(viewer.id, user.id)
        }
        call.respondJson(mapOf("rooms" to rooms.map(::roomPayload), "nextCursor" to null))
    }

    get("/rooms") {
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, Limits.ROOM_PAGE_SIZE)
            ?: Limits.ROOM_PAGE_SIZE
        val (items, next) = services.rooms.list(
            viewerId = viewer?.id,
            cursor = call.request.queryParameters["cursor"],
            limit = limit,
            locationName = call.request.queryParameters["locationName"],
            placeId = call.request.queryParameters["placeId"],
            locationId = call.request.queryParameters["locationId"],
        )
        call.respondJson(mapOf("rooms" to items.map(::roomPayload), "nextCursor" to next))
    }

    get("/me/rooms") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.respondJson(mapOf("rooms" to services.rooms.mine(user.id).map(::roomPayload), "nextCursor" to null))
    }

    post("/rooms") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val room = try {
            services.rooms.create(
                user,
                Jsons.text(body, "name"),
                Jsons.text(body, "description"),
                Jsons.text(body, "locationName"),
                Jsons.text(body, "placeId").takeIf { it.isNotBlank() },
                Jsons.text(body, "locationId").takeIf { it.isNotBlank() },
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(roomPayload(room), HttpStatusCode.Created)
    }

    patch("/rooms/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val room = try {
            services.rooms.edit(user, call.parameters["id"].orEmpty(), Jsons.text(body, "name"), Jsons.text(body, "description"))
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(roomPayload(room))
    }

    get("/rooms/{id}") {
        val viewer = call.user(services)
        val room = try {
            services.rooms.get(call.parameters["id"].orEmpty(), viewer?.id)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(roomPayload(room))
    }

    patch("/rooms/{id}/members/me/name") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val room = try {
            services.rooms.changeMemberName(user, call.parameters["id"].orEmpty(), Jsons.text(body, "name"))
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(roomPayload(room))
    }

    post("/rooms/{id}/say") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        try {
            services.rooms.say(user, call.parameters["id"].orEmpty(), Jsons.text(body, "text"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    post("/rooms/{id}/actions") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val room = try {
            services.rooms.addAction(user, call.parameters["id"].orEmpty(), Jsons.text(body, "text"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(roomPayload(room), HttpStatusCode.Created)
    }

    patch("/rooms/{id}/actions/{actionId}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val room = try {
            services.rooms.editAction(
                user,
                call.parameters["id"].orEmpty(),
                call.parameters["actionId"].orEmpty(),
                Jsons.text(body, "text"),
            )
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(roomPayload(room))
    }

    delete("/rooms/{id}/actions/{actionId}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val room = try {
            services.rooms.deleteAction(user, call.parameters["id"].orEmpty(), call.parameters["actionId"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(roomPayload(room))
    }

    post("/rooms/{id}/join") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val room = try {
            services.rooms.join(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(roomPayload(room))
    }

    post("/rooms/{id}/leave") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val room = try {
            services.rooms.leave(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(roomPayload(room))
    }

    post("/rooms/{id}/chat") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val chat = try {
            services.rooms.startChat(user, call.parameters["id"].orEmpty(), parseUserIds(body), parseActionIds(body))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat), HttpStatusCode.Created)
    }

    delete("/rooms/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.rooms.delete(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/wants") {
        val viewer = call.user(services)
        call.respondJson(mapOf("wants" to services.wants.listAll(viewer?.id).map(::wantPayload)))
    }

    get("/doing-nows") {
        val viewer = call.user(services)
        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: Limits.DOING_NOW_PAGE_SIZE
        val page = services.doingNows.list(viewer?.id, call.request.queryParameters["cursor"], limit)
        call.respondJson(page)
    }

    post("/doing-nows") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val result = try {
            services.doingNows.share(user, Jsons.text(body, "name"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(result, if (result.created) HttpStatusCode.Created else HttpStatusCode.OK)
    }

    post("/doing-nows/{id}/notifications") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val enabled = body.path("enabled")
        if (!enabled.isBoolean) return@post call.fail("invalid_doing_now")
        val item = try {
            services.doingNows.toggleNotifications(user, call.parameters["id"].orEmpty(), enabled.asBoolean())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(item)
    }

    post("/doing-now-shares/{id}/chat") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val shareId = call.parameters["id"].orEmpty()
        val existing = services.repo.findDoingNowShare(shareId)?.chatId?.let(services.repo::findChat) != null
        val chat = try {
            services.doingNows.openGroupChat(user, shareId)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(
            ChatService.chatPayload(chat),
            if (existing) HttpStatusCode.OK else HttpStatusCode.Created,
        )
    }

    post("/wants") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val opened = try {
            services.wants.open(user, Jsons.text(body, "name"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(
            wantPayload(services.wants.view(opened.want, user.id)),
            if (opened.created) HttpStatusCode.Created else HttpStatusCode.OK,
        )
    }

    get("/wants/{id}") {
        val viewer = call.user(services)
        val want = try {
            services.wants.get(call.parameters["id"].orEmpty(), viewer?.id)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(wantPayload(want))
    }

    get("/wants/{id}/updates") {
        val wantId = call.parameters["id"].orEmpty()
        val page = try {
            services.updates.list(UpdateTargetType.WANT, wantId)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("updates" to page.items.map(::updatePayload)))
    }

    post("/wants/{id}/updates") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        if (user.paused) return@post call.fail("account_paused")
        val body = Jsons.parse(call.receiveText())
        val item = try {
            services.updates.add(
                user,
                UpdateTargetType.WANT,
                call.parameters["id"].orEmpty(),
                Jsons.text(body, "text"),
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(updatePayload(item), HttpStatusCode.Created)
    }

    post("/wants/{id}/chat") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val chat = try {
            services.wants.startChat(user, call.parameters["id"].orEmpty(), parseUserIds(body))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat), HttpStatusCode.Created)
    }

    post("/wants/{id}/join") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val want = try {
            services.wants.join(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(wantPayload(services.wants.view(want, user.id)))
    }

    post("/wants/{id}/leave") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val want = try {
            services.wants.leave(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(wantPayload(services.wants.view(want, user.id)))
    }

    get("/me/wants") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.respondJson(mapOf("wants" to services.repo.wantsForUser(user.id).map { wantPayload(services.wants.view(it, user.id)) }))
    }

    get("/users/{id}/wants") {
        val profile = services.repo.findUser(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val viewer = call.user(services)
        call.respondJson(
            mapOf(
                "wants" to services.repo.wantsForUser(profile.id).map { want ->
                    wantPayload(services.wants.view(want, viewer?.id))
                },
            ),
        )
    }

    get("/users/{id}") {
        val user = services.repo.findUser(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val viewer = call.user(services)?.takeIf { it.id != user.id }
        call.respondJson(
            mapOf(
                "id" to user.id,
                "name" to user.name,
                "photoUrl" to user.profilePhotoPath?.let { "/api/users/${user.id}/photo" },
                "location" to user.location,
                "intro" to user.intro,
                "isFriend" to (viewer?.let { services.repo.isFriend(it.id, user.id) } ?: false),
                "addedYou" to (viewer?.let { services.repo.isFriend(user.id, it.id) } ?: false),
            ),
        )
    }

    post("/users/{id}/friend") {
        val actor = call.user(services) ?: return@post call.fail("unauthorized")
        try {
            services.friends.add(actor, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true, "isFriend" to true))
    }

    delete("/users/{id}/friend") {
        val actor = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.friends.remove(actor, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true, "isFriend" to false))
    }

    get("/users/{id}/posts") {
        val user = services.repo.findUser(call.parameters["id"].orEmpty()) ?: return@get call.fail("not_found")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 48) ?: 24
        val viewer = call.user(services)
        val page = services.repo.postsByAuthor(user.id, call.request.queryParameters["cursor"], limit, viewer?.id)
        call.respondJson(
            mapOf(
                "posts" to page.items.map(::postPayload),
                "nextCursor" to page.nextCursor,
                "count" to services.repo.countPostsByAuthor(user.id, viewer?.id),
            ),
        )
    }

    patch("/posts/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@patch call.fail("not_found")
        if (post.userId != user.id) return@patch call.fail("not_found")
        val message = Jsons.text(Jsons.parse(call.receiveText()), "message").trim()
        if (message.length !in 1..Limits.MESSAGE_MAX) return@patch call.fail("invalid_message")
        services.repo.updatePostMessage(post.id, message)
        call.respondJson(mapOf("ok" to true, "message" to message))
    }

    delete("/posts/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@delete call.fail("not_found")
        if (post.userId != user.id) return@delete call.fail("not_found")
        services.repo.deletePost(post.id)
        deletePostPhotos(services, post)
        call.respondJson(mapOf("ok" to true))
    }

    get("/admin/me") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        if (services.repo.findAdmin(user.id) != null || services.repo.claimFirstAdmin(user.id, services.clock())) {
            call.respondJson(mapOf("admin" to true))
        } else {
            call.fail("forbidden")
        }
    }

    get("/admin/users") {
        call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.repo.usersPage(call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "users" to page.items.map(::adminUserPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    post("/admin/users/{id}/pause") {
        call.requireAdmin(services) ?: return@post
        val user = services.repo.setUserPaused(call.parameters["id"].orEmpty(), true) ?: return@post call.fail("not_found")
        call.respondJson(mapOf("id" to user.id, "paused" to user.paused))
    }

    post("/admin/users/{id}/unpause") {
        call.requireAdmin(services) ?: return@post
        val user = services.repo.setUserPaused(call.parameters["id"].orEmpty(), false) ?: return@post call.fail("not_found")
        call.respondJson(mapOf("id" to user.id, "paused" to user.paused))
    }

    get("/admin/posts") {
        call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val page = services.repo.adminPosts(call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "posts" to page.items.map(::adminPostPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    delete("/admin/posts/{id}") {
        call.requireAdmin(services) ?: return@delete
        val post = services.repo.findPost(call.parameters["id"].orEmpty()) ?: return@delete call.fail("not_found")
        services.repo.deletePost(post.id)
        deletePostPhotos(services, post)
        call.respondJson(mapOf("ok" to true))
    }

    get("/admin/comments") {
        call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 50
        val page = services.repo.adminComments(call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "comments" to page.items.map(::commentPayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    delete("/admin/comments/{id}") {
        val user = call.requireAdmin(services) ?: return@delete
        try {
            services.comments.remove(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/admin/rooms") {
        val admin = call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, Limits.ROOM_PAGE_SIZE)
            ?: Limits.ROOM_PAGE_SIZE
        val (items, next) = services.rooms.list(admin.id, call.request.queryParameters["cursor"], limit)
        call.respondJson(mapOf("rooms" to items.map(::roomPayload), "nextCursor" to next))
    }

    delete("/admin/rooms/{id}") {
        call.requireAdmin(services) ?: return@delete
        try {
            services.rooms.delete(call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/admin/wants") {
        val admin = call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 50
        val page = services.repo.adminWants(call.request.queryParameters["cursor"], limit)
        call.respondJson(
            mapOf(
                "wants" to page.items.map { wantPayload(services.wants.view(it, admin.id)) },
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    delete("/admin/wants/{id}") {
        call.requireAdmin(services) ?: return@delete
        try {
            services.wants.delete(call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/admin/doing-nows") {
        val admin = call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, Limits.DOING_NOW_PAGE_SIZE)
            ?: Limits.DOING_NOW_PAGE_SIZE
        val page = services.doingNows.list(admin.id, call.request.queryParameters["cursor"], limit, popularFirst = false)
        call.respondJson(page)
    }

    delete("/admin/doing-nows/{id}") {
        call.requireAdmin(services) ?: return@delete
        try {
            services.doingNows.delete(call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/admin/things") {
        val admin = call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: Limits.THING_PAGE_SIZE
        val (items, next) = services.things.list(
            admin.id,
            emptyList(),
            popularFirst = false,
            call.request.queryParameters["cursor"],
            limit,
        )
        call.respondJson(mapOf("things" to items.map(::thingPayload), "nextCursor" to next))
    }

    delete("/admin/things/{id}") {
        call.requireAdmin(services) ?: return@delete
        try {
            services.things.adminDelete(call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    patch("/admin/things/{id}") {
        val admin = call.requireAdmin(services) ?: return@patch
        val body = Jsons.parse(call.receiveText())
        val view = try {
            services.things.adminEdit(
                actor = admin,
                id = call.parameters["id"].orEmpty(),
                text = if (body.has("text")) Jsons.text(body, "text") else null,
                topicId = if (body.has("topicId")) Jsons.text(body, "topicId") else null,
            )
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(thingPayload(view))
    }

    get("/admin/topics") {
        call.requireAdmin(services) ?: return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 50
        call.respondJson(mapOf("topics" to services.things.adminTopics(limit).map(::topicPayload)))
    }

    delete("/admin/topics/{id}") {
        call.requireAdmin(services) ?: return@delete
        try {
            services.things.adminDeleteTopic(call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/statuses") {
        call.respondJson(mapOf("statuses" to services.currentStatuses.list().map(::currentStatusPayload)))
    }

    post("/statuses") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val status = try {
            services.currentStatuses.create(
                user,
                Jsons.text(body, "text"),
                Jsons.text(body, "duration").takeIf { it.isNotBlank() },
            )
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(currentStatusPayload(status), HttpStatusCode.Created)
    }

    get("/me/statuses") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.respondJson(mapOf("statuses" to services.currentStatuses.mine(user).map(::currentStatusPayload)))
    }

    delete("/statuses/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        try {
            services.currentStatuses.delete(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    post("/statuses/{id}/message") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val chat = try {
            services.currentStatuses.message(user, call.parameters["id"].orEmpty(), Jsons.text(body, "text"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat), HttpStatusCode.Created)
    }

    get("/chats") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 50
        val type = call.request.queryParameters["type"]?.takeIf { it == ChatType.GROUP || it == ChatType.DIRECT }
        val page = services.chats.list(user, call.request.queryParameters["cursor"], limit, type)
        call.respondJson(
            mapOf(
                "chats" to page.items.map(ChatService::chatPayload),
                "nextCursor" to page.nextCursor,
                "unreadCount" to page.unreadCount,
            ),
        )
    }

    get("/chats/stream") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        call.response.cacheControl(CacheControl.NoCache(null))
        call.response.headers.append(HttpHeaders.Connection, "keep-alive")
        call.response.headers.append("X-Accel-Buffering", "no")
        val queue = java.util.concurrent.LinkedBlockingQueue<String>()
        val cancel = services.chatHub.subscribe(user.id) { json -> queue.offer(json) }
        try {
            call.respondBytesWriter(contentType = ContentType.parse("text/event-stream")) {
                writeStringUtf8("event: ready\ndata: {}\n\n")
                flush()
                var idle = 0
                while (!isClosedForWrite) {
                    val event = queue.poll()
                    if (event != null) {
                        idle = 0
                        writeStringUtf8("data: $event\n\n")
                        flush()
                    } else {
                        delay(400)
                        idle += 400
                        if (idle >= 15_000) {
                            writeStringUtf8(": ping\n\n")
                            flush()
                            idle = 0
                        }
                    }
                }
            }
        } finally {
            cancel()
        }
    }

    get("/chats/direct/{userId}") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val chat = services.chats.findDirect(user, call.parameters["userId"].orEmpty())
            ?: return@get call.fail("not_found")
        call.respondJson(ChatService.chatPayload(chat))
    }

    post("/chats") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val item = try {
            val otherId = Jsons.text(body, "userId")
            if (otherId.isNotBlank()) {
                services.chats.createDirect(user, otherId, Jsons.text(body, "text"))
            } else {
                services.chats.createGroup(user, Jsons.text(body, "name"))
            }
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(item), HttpStatusCode.Created)
    }

    get("/chats/{id}") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val chat = try {
            services.chats.get(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        val payload = ChatService.chatPayload(chat).toMutableMap()
        payload["defaultReactions"] = services.chats.defaultReactions(chat.id)
        call.respondJson(payload)
    }

    post("/chats/{id}/read") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        try {
            services.chats.read(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true, "unreadCount" to services.repo.unreadChatNotificationCount(user.id)))
    }

    post("/chats/{id}/leave") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val photos = try {
            services.chats.leave(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        photos.forEach { services.uploads.delete(it) }
        call.respondJson(mapOf("ok" to true))
    }

    delete("/chats/{id}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val photos = try {
            services.chats.deleteGroup(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        photos.forEach { services.uploads.delete(it) }
        call.respondJson(mapOf("ok" to true))
    }

    patch("/chats/{id}") {
        val user = call.user(services) ?: return@patch call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val chat = try {
            services.chats.renameGroup(user, call.parameters["id"].orEmpty(), Jsons.text(body, "name"))
        } catch (error: TownException) {
            return@patch call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat))
    }

    get("/chats/{id}/members") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val members = try {
            services.chats.members(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("members" to members.map(::chatMemberPayload)))
    }

    post("/chats/{id}/members") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val body = Jsons.parse(call.receiveText())
        val chat = try {
            services.chats.addMember(user, call.parameters["id"].orEmpty(), Jsons.text(body, "userId"))
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat))
    }

    delete("/chats/{id}/members/{userId}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val chat = try {
            services.chats.removeMember(user, call.parameters["id"].orEmpty(), call.parameters["userId"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat))
    }

    post("/chats/{id}/members/{userId}/owner") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val chat = try {
            services.chats.makeOwner(user, call.parameters["id"].orEmpty(), call.parameters["userId"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.chatPayload(chat))
    }

    get("/chats/{id}/messages") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, Limits.CHAT_MESSAGE_PAGE_SIZE)
            ?: Limits.CHAT_MESSAGE_PAGE_SIZE
        val page = try {
            services.chats.messages(user, call.parameters["id"].orEmpty(), call.request.queryParameters["cursor"], limit)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(
            mapOf(
                "messages" to page.items.map(ChatService::messagePayload),
                "nextCursor" to page.nextCursor,
            ),
        )
    }

    post("/chats/{id}/messages") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val contentType = call.request.headers[HttpHeaders.ContentType].orEmpty()
        val text: String
        val photos: List<ByteArray>
        if (contentType.contains("multipart", ignoreCase = true)) {
            val form = call.formParts()
            text = form.text("text")
            photos = form.files("photo")
        } else {
            text = Jsons.text(Jsons.parse(call.receiveText()), "text")
            photos = emptyList()
        }
        if (photos.size > Limits.PHOTOS_MAX) return@post call.fail("too_many_photos")
        val paths = mutableListOf<String>()
        for (photo in photos) {
            val jpeg = try {
                services.images.prepareChatPhoto(photo)
            } catch (_: Exception) {
                return@post call.fail("invalid_photo")
            }
            paths += services.uploads.writeChat(jpeg)
        }
        val item = try {
            services.chats.send(user, call.parameters["id"].orEmpty(), text, paths)
        } catch (error: TownException) {
            paths.forEach { services.uploads.delete(it) }
            return@post call.fail(error.code)
        }
        call.respondJson(ChatService.messagePayload(item), HttpStatusCode.Created)
    }

    delete("/chats/{id}/messages/{messageId}") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val photos = try {
            services.chats.deleteMessage(user, call.parameters["id"].orEmpty(), call.parameters["messageId"].orEmpty())
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        photos.forEach { services.uploads.delete(it) }
        call.respondJson(mapOf("ok" to true))
    }

    get("/chats/{id}/messages/{messageId}/reactions") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val details = try {
            services.chats.reactionDetails(user, call.parameters["id"].orEmpty(), call.parameters["messageId"].orEmpty())
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("reactions" to details.map(ChatService::reactionDetailPayload)))
    }

    post("/chats/{id}/messages/{messageId}/reactions") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        val emoji = Jsons.text(Jsons.parse(call.receiveText()), "emoji")
        val counts = try {
            services.chats.react(user, call.parameters["id"].orEmpty(), call.parameters["messageId"].orEmpty(), emoji)
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("reactions" to counts.map(ChatService::reactionPayload)))
    }

    delete("/chats/{id}/messages/{messageId}/reactions") {
        val user = call.user(services) ?: return@delete call.fail("unauthorized")
        val emoji = Jsons.text(Jsons.parse(call.receiveText()), "emoji")
        val counts = try {
            services.chats.unreact(user, call.parameters["id"].orEmpty(), call.parameters["messageId"].orEmpty(), emoji)
        } catch (error: TownException) {
            return@delete call.fail(error.code)
        }
        call.respondJson(mapOf("reactions" to counts.map(ChatService::reactionPayload)))
    }

    post("/chats/{id}/typing") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        try {
            services.chats.typing(user, call.parameters["id"].orEmpty())
        } catch (error: TownException) {
            return@post call.fail(error.code)
        }
        call.respondJson(mapOf("ok" to true))
    }

    get("/chats/{id}/media/{name}") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val chatId = call.parameters["id"].orEmpty()
        try {
            services.chats.get(user, chatId)
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        val name = call.parameters["name"].orEmpty()
        if (name.length !in 1..80 || name.any { !it.isLetterOrDigit() && it != '.' && it != '_' && it != '-' } || name.contains("..")) {
            return@get call.fail("not_found")
        }
        val file = services.uploads.resolve("chats/$name") ?: return@get call.fail("not_found")
        call.response.headers.append("Cache-Control", "private, max-age=300")
        call.respondBytes(file.readBytes(), ContentType.Image.JPEG)
    }

    get("/chats/{id}/people") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val people = try {
            services.chats.searchPeopleToAdd(
                user,
                call.parameters["id"].orEmpty(),
                call.request.queryParameters["q"].orEmpty(),
                20,
            )
        } catch (error: TownException) {
            return@get call.fail(error.code)
        }
        call.respondJson(mapOf("people" to people.map { attendeePayload(it, includePhone = false) }))
    }

    get("/people") {
        val user = call.user(services) ?: return@get call.fail("unauthorized")
        val people = services.chats.searchPeople(user, call.request.queryParameters["q"].orEmpty(), emptySet(), 20)
        call.respondJson(mapOf("people" to people.map { attendeePayload(it, includePhone = false) }))
    }

    post("/chats/notices/read") {
        val user = call.user(services) ?: return@post call.fail("unauthorized")
        services.chats.markListNoticesRead(user)
        call.respondJson(mapOf("ok" to true, "unreadCount" to services.repo.unreadChatNotificationCount(user.id)))
    }
}

fun Route.mediaRoutes(services: TownServices) {
    val images = ImageOps()
    get("/media/{kind}/{name}") {
        val kind = call.parameters["kind"].orEmpty()
        val file = services.uploads.publicFile(kind, call.parameters["name"].orEmpty())
            ?: return@get call.respondText("Not found", status = HttpStatusCode.NotFound)
        if (kind == "avatars" && file.extension.equals("png", true)) {
            call.response.headers.append("Cache-Control", "public, max-age=300")
            call.respondBytes(trimmedAvatar(images, file), ContentType.Image.PNG)
            return@get
        }
        val type = when {
            file.extension.equals("mp3", true) -> ContentType.Audio.MPEG
            file.extension.equals("png", true) -> ContentType.Image.PNG
            else -> ContentType.Image.JPEG
        }
        call.response.headers.append("Cache-Control", "public, max-age=86400")
        call.respondBytes(file.readBytes(), type)
    }
}

private fun trimmedAvatar(images: ImageOps, file: File): ByteArray {
    val source = images.read(file.readBytes())
    val trimmed = images.trimToContent(source)
    val fitted = images.limitEdge(trimmed, Limits.AVATAR_MAX_EDGE)
    if (fitted.width == source.width && fitted.height == source.height) return file.readBytes()
    val bytes = images.writePng(fitted)
    file.writeBytes(bytes)
    return bytes
}

private suspend fun ApplicationCall.fail(code: String) {
    respondText(Jsons.write(mapOf("error" to code)), ContentType.Application.Json, statusFor(code))
}

private suspend fun ApplicationCall.respondJson(value: Any?, status: HttpStatusCode = HttpStatusCode.OK) {
    respondText(Jsons.write(value), ContentType.Application.Json, status)
}

private fun currentStatusPayload(status: CurrentStatusView): Map<String, Any?> {
    val payload = mapOf(
        "id" to status.id,
        "userId" to status.userId,
        "userName" to status.userName,
        "photoUrl" to status.profilePhotoPath?.let { "/api/users/${status.userId}/photo" },
        "text" to status.text,
        "createdAt" to status.createdAt,
        "expiresAt" to status.expiresAt,
    )
    val translations = status.translations ?: return payload
    return payload + (
        "translations" to mapOf(
            "status" to translations.status,
            "en" to translations.locales["en"].orEmpty(),
            "vi" to translations.locales["vi"].orEmpty(),
        )
    )
}

private fun statusFor(code: String): HttpStatusCode = when (code) {
    "unauthorized", "bad_credentials" -> HttpStatusCode.Unauthorized
    "forbidden", "account_paused" -> HttpStatusCode.Forbidden
    "not_found" -> HttpStatusCode.NotFound
    "unavailable", "qwen_not_configured" -> HttpStatusCode.ServiceUnavailable
    "rate_limited" -> HttpStatusCode.TooManyRequests
    "phone_taken", "avatar_busy", "avatar_not_failed", "music_busy", "music_not_failed", "already_member" -> HttpStatusCode.Conflict
    else -> HttpStatusCode.BadRequest
}

private suspend fun ApplicationCall.requireAdmin(services: TownServices): UserRecord? {
    val user = user(services) ?: run {
        fail("unauthorized")
        return null
    }
    if (services.repo.findAdmin(user.id) == null) {
        fail("forbidden")
        return null
    }
    return user
}

private fun ApplicationCall.user(services: TownServices): UserRecord? {
    val token = sessionToken() ?: return null
    val session = services.repo.findSession(token) ?: return null
    if (session.expiresAt <= services.clock()) {
        services.repo.deleteSession(token)
        return null
    }
    return services.repo.findUser(session.userId)
}

private fun ApplicationCall.session(services: TownServices, userId: String): String {
    val token = services.tokens()
    services.repo.createSession(token, userId, services.clock() + SESSION_SECONDS * 1000L)
    response.cookies.append(sessionCookie(token, services.config, SESSION_SECONDS))
    return token
}

private fun ApplicationCall.clearSession(services: TownServices) {
    response.cookies.append(sessionCookie("", services.config, -1))
}

private fun sessionCookie(value: String, config: AppConfig, maxAge: Int) = Cookie(
    name = SESSION_COOKIE,
    value = value,
    encoding = CookieEncoding.RAW,
    maxAge = maxAge,
    path = "/",
    secure = config.cookieSecure,
    httpOnly = true,
    extensions = mapOf("SameSite" to config.cookieSameSite),
)

private fun ApplicationCall.bearerToken(): String? =
    request.headers[HttpHeaders.Authorization]
        ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
        ?.substring(7)
        ?.trim()
        ?.takeIf { it.isNotBlank() }

private fun ApplicationCall.sessionToken(): String? =
    bearerToken() ?: requestCookie()

private fun ApplicationCall.markAndroidLaunchIfNeeded(services: TownServices, user: UserRecord): UserRecord {
    if (request.headers["X-Saigon-Client"]?.trim()?.equals("android", ignoreCase = true) != true) return user
    services.repo.markAndroidLaunch(user.id, services.clock())
    return services.repo.findUser(user.id) ?: user
}

private fun ApplicationCall.requestCookie(): String? =
    request.cookies[SESSION_COOKIE]?.takeIf { it.isNotBlank() }

private fun mePayload(user: UserRecord, services: TownServices) = mapOf(
    "id" to user.id,
    "name" to user.name,
    "phone" to PhoneNumbers.display(user.phone),
    "location" to user.location,
    "placeId" to user.placeId,
    "locationId" to user.locationId,
    "lat" to user.lat,
    "lng" to user.lng,
    "intro" to user.intro,
    "language" to user.language,
    "hasProfilePhoto" to (user.profilePhotoPath != null),
    "photoUrl" to if (user.profilePhotoPath != null) "/api/me/photo" else null,
    "paused" to user.paused,
    "admin" to (services.repo.findAdmin(user.id) != null),
    "hasAndroidApp" to (user.androidLaunchedAt > 0 || services.repo.fcmTokensFor(user.id).isNotEmpty()),
    "selectedTopics" to user.selectedTopics,
    "dismissedPlans" to user.dismissedPlans,
)

private fun avatarPayload(avatar: AvatarRecord) = mapOf(
    "id" to avatar.id,
    "prompt" to avatar.prompt,
    "status" to avatar.status,
    "imageUrl" to avatar.imagePath?.let { "/media/$it" },
    "error" to avatar.error,
    "createdAt" to avatar.createdAt,
)

private fun productPayload(product: ProductRecord, seller: UserRecord?) = mapOf(
    "id" to product.id,
    "userId" to product.userId,
    "name" to product.name,
    "price" to product.price,
    "category" to product.category,
    "description" to product.description,
    "photoUrls" to product.photoPaths.map { "/media/$it" },
    "sellerName" to seller?.name,
    "sellerPhotoUrl" to seller?.let { user -> user.profilePhotoPath?.let { "/api/users/${user.id}/photo" } },
    "sellerLocation" to seller?.location,
    "sellerIntro" to seller?.intro,
    "createdAt" to product.createdAt,
)

private fun productOrderPayload(order: ProductOrderRecord) = mapOf(
    "id" to order.id,
    "buyerId" to order.buyerId,
    "sellerId" to order.sellerId,
    "productId" to order.productId,
    "productName" to order.productName,
    "price" to order.price,
    "contactMethod" to order.contactMethod,
    "message" to order.message,
    "contactChatId" to order.contactChatId,
    "resolved" to order.resolved,
    "createdAt" to order.createdAt,
)

private fun activityPayload(view: ActivityView): Map<String, Any?> {
    val activity = view.activity
    val hostId = activity.hostUserId
    val payload = mapOf(
        "id" to activity.id,
        "createdBy" to activity.createdBy,
        "emoji" to activity.emoji,
        "name" to activity.name,
        "description" to activity.description,
        "locationName" to activity.locationName,
        "locationId" to activity.locationId,
        "placeId" to activity.placeId,
        "lat" to activity.lat,
        "lng" to activity.lng,
        "hostUserId" to hostId,
        "host" to view.host?.let { attendeePayload(it, includePhone = false) + mapOf("host" to true) },
        "schedule" to activity.schedule.map { slot ->
            mapOf(
                "dayOfWeek" to slot.dayOfWeek,
                "startMinutes" to slot.startMinutes,
                "endMinutes" to slot.endMinutes,
            )
        },
        "interestedCount" to activity.interestedCount,
        "interested" to view.interested,
        "interestedPeople" to view.interestedPeople.map { person ->
            attendeePayload(person, includePhone = false) + mapOf("host" to (hostId != null && person.id == hostId))
        },
        "photoUrls" to view.photoPaths.map { "/media/$it" },
        "postCount" to view.postCount,
        "activityCount" to view.activityCount,
        "activityEmojis" to view.activityEmojis,
        "hasActivities" to view.hasActivities,
        "locationPhotoUrl" to view.locationPhotoPath?.let { "/media/$it" },
        "createdAt" to activity.createdAt,
    )
    val translations = activity.translations ?: return payload
    return payload + (
        "translations" to mapOf(
            "status" to translations.status,
            "en" to translations.locales["en"].orEmpty(),
            "vi" to translations.locales["vi"].orEmpty(),
        )
    )
}

private fun thingPayload(view: ThingView): Map<String, Any?> {
    val thing = view.thing
    val payload = mapOf(
        "id" to thing.id,
        "createdBy" to thing.createdBy,
        "authorName" to view.authorName,
        "authorPhotoUrl" to view.authorPhotoPath?.let { "/api/users/${thing.createdBy}/photo" },
        "text" to thing.text,
        "topicId" to thing.topicId,
        "topicName" to view.topicName,
        "photoUrl" to thing.photoPath?.let { "/media/$it" },
        "interestedCount" to thing.interestedCount,
        "interested" to view.interested,
        "interestedPeople" to view.interestedPeople.map { attendeePayload(it, includePhone = false) },
        "createdAt" to thing.createdAt,
    )
    val thingTranslations = thing.translations
    val topicTranslations = view.topicTranslations
    val status = thingTranslations?.status ?: topicTranslations?.status ?: return payload
    fun localeFields(locale: String): Map<String, String> {
        val fields = thingTranslations?.locales?.get(locale).orEmpty().toMutableMap()
        topicTranslations?.locales?.get(locale)?.get("name")?.let { fields["topicName"] = it }
        return fields
    }
    return payload + (
        "translations" to mapOf(
            "status" to status,
            "en" to localeFields("en"),
            "vi" to localeFields("vi"),
        )
    )
}

private fun topicPayload(topic: TopicRecord): Map<String, Any?> {
    val payload = mapOf(
        "id" to topic.id,
        "name" to topic.name,
        "slug" to topic.slug,
        "thingCount" to topic.thingCount,
        "createdAt" to topic.createdAt,
    )
    val translations = topic.translations ?: return payload
    return payload + (
        "translations" to mapOf(
            "status" to translations.status,
            "en" to translations.locales["en"].orEmpty(),
            "vi" to translations.locales["vi"].orEmpty(),
        )
    )
}

private fun proposalPayload(view: ProposalView): Map<String, Any?> {
    val proposal = view.proposal
    val payload = mapOf(
        "id" to proposal.id,
        "thingId" to proposal.thingId,
        "thingText" to view.thingText,
        "senderId" to proposal.senderId,
        "senderName" to view.senderName,
        "senderPhotoUrl" to view.senderPhotoPath?.let { "/api/users/${proposal.senderId}/photo" },
        "note" to proposal.note,
        "createdAt" to proposal.createdAt,
        "expiresAt" to proposal.expiresAt,
        "chatId" to proposal.chatId,
        "cancelled" to (proposal.cancelledAt != null),
        "topicName" to view.topicName,
        "lastMessageText" to view.chatSummary?.lastMessageText.orEmpty(),
        "lastMessageSenderName" to view.chatSummary?.lastMessageSenderName.orEmpty(),
        "unreadCount" to (view.chatSummary?.unreadCount ?: 0L),
        "people" to view.people.map { person ->
            mapOf(
                "id" to person.userId,
                "name" to person.name,
                "photoUrl" to person.photoPath?.let { "/api/users/${person.userId}/photo" },
                "location" to person.location,
                "status" to person.status,
            )
        },
    )
    val thingTranslations = view.thingTranslations
    val topicTranslations = view.topicTranslations
    val status = thingTranslations?.status ?: topicTranslations?.status ?: return payload
    fun localeFields(locale: String): Map<String, String> {
        val fields = mutableMapOf<String, String>()
        thingTranslations?.locales?.get(locale)?.get("text")?.let { fields["text"] = it }
        topicTranslations?.locales?.get(locale)?.get("name")?.let { fields["topicName"] = it }
        return fields
    }
    return payload + (
        "translations" to mapOf(
            "status" to status,
            "en" to localeFields("en"),
            "vi" to localeFields("vi"),
        )
    )
}

private fun productOrderViewPayload(view: ProductOrderView) = productOrderPayload(view.order) + mapOf(
    "buyerName" to view.buyerName,
    "buyerPhone" to view.buyerPhone,
    "buyerPhotoUrl" to view.buyerPhotoPath?.let { "/api/users/${view.order.buyerId}/photo" },
    "buyerLocation" to view.buyerLocation,
    "buyerIntro" to view.buyerIntro,
)

private fun musicPayload(music: MusicRecord) = mapOf(
    "id" to music.id,
    "name" to music.name,
    "prompt" to music.prompt,
    "status" to music.status,
    "audioUrl" to music.audioPath?.let { "/media/$it" },
    "error" to music.error,
    "gender" to music.gender,
    "instrumental" to music.instrumental,
    "lyrics" to music.lyrics,
    "createdAt" to music.createdAt,
)

private fun checkInPayload(checkIn: CheckInView) = mapOf(
    "postId" to checkIn.postId,
    "message" to checkIn.message,
    "authorId" to checkIn.authorId,
    "authorName" to checkIn.authorName,
    "authorPhotoUrl" to checkIn.authorPhotoPath?.let { "/api/users/${checkIn.authorId}/photo" },
    "location" to checkIn.location,
    "placeId" to checkIn.placeId,
    "locationId" to checkIn.locationId,
    "lat" to checkIn.lat,
    "lng" to checkIn.lng,
    "untilAt" to checkIn.untilAt,
    "postCount" to checkIn.postCount,
    "activityCount" to checkIn.activityCount,
    "activityEmojis" to checkIn.activityEmojis,
    "hasActivities" to checkIn.hasActivities,
    "photoUrl" to checkIn.photoPath?.let { "/media/$it" },
)

private fun postPayload(item: FeedItem) = mapOf(
    "id" to item.id,
    "authorId" to item.authorId,
    "authorName" to item.authorName,
    "authorPhotoUrl" to if (item.authorPhotoPath != null) "/api/posts/${item.id}/author-photo" else null,
    "authorLocation" to item.authorLocation,
    "authorIntro" to item.authorIntro,
    "message" to item.message,
    "location" to item.location,
    "photoUrl" to item.photoPath.takeIf { it.isNotBlank() }?.let { "/media/$it" },
    "photoUrls" to item.extraPhotoPaths.map { "/media/$it" },
    "avatarUrl" to item.avatarPath?.let { "/media/$it" },
    "createdAt" to item.createdAt,
    "musicName" to item.musicName,
    "musicUrl" to item.musicPath?.let { "/media/$it" },
    "quickReplies" to item.quickReplies,
    "commentCount" to item.commentCount,
    "comments" to item.previewComments.map(::commentPayload),
    "communityId" to item.communityId,
    "communityName" to item.communityName,
    "communityEmoji" to item.communityEmoji,
    "communityOnly" to item.communityOnly,
    "placeId" to item.placeId,
    "locationId" to item.locationId,
    "lat" to item.lat,
    "lng" to item.lng,
    "eventStartAt" to item.eventStartAt,
    "eventEndAt" to item.eventEndAt,
    "eventPrice" to item.eventPrice,
    "eventMinAttendees" to item.eventMinAttendees,
    "eventMaxAttendees" to item.eventMaxAttendees,
    "attendeeCount" to item.attendeeCount,
    "joined" to item.joined,
    "attendees" to item.attendees.map { attendeePayload(it, includePhone = false) },
    "pollOptions" to item.pollOptions.map { pollOptionPayload(it, includePhone = false) },
    "hasQuestion" to item.hasQuestion,
    "questionTitle" to item.questionTitle,
    "answerCount" to item.answerCount,
    "answered" to item.answered,
    "ctaTitle" to item.ctaTitle,
    "ctaText" to item.ctaText,
    "ctaDestination" to item.ctaDestination,
    "ctaUrl" to item.ctaUrl.takeIf { it.isNotBlank() },
    "authorZaloUrl" to item.authorZaloUrl,
    "openChatId" to item.openChatId,
    "openChatName" to item.openChatName.takeIf { item.openChatId != null },
    "openChatExpiresAt" to item.openChatExpiresAt,
    "openChatRemaining" to item.openChatRemaining,
    "openChatJoined" to item.openChatJoined,
)

private fun communityPayload(
    community: quest.saigon.town.CommunityRecord,
    joined: Boolean,
    latestPosts: List<quest.saigon.town.CommunityPostPhoto> = emptyList(),
    members: List<quest.saigon.town.CommunityMember> = emptyList(),
) = mapOf(
    "id" to community.id,
    "name" to community.name,
    "emoji" to community.emoji,
    "description" to community.description,
    "memberCount" to community.memberCount,
    "joined" to joined,
    "createdAt" to community.createdAt,
    "latestPosts" to latestPosts.map { mapOf("id" to it.id, "photoUrl" to "/media/${it.photoPath}") },
    "members" to members.map {
        mapOf(
            "id" to it.id,
            "name" to it.name,
            "photoUrl" to if (it.profilePhotoPath != null) "/api/users/${it.id}/photo" else null,
        )
    },
)

private fun wantPayload(view: WantView): Map<String, Any?> {
    val payload = mapOf(
        "id" to view.want.id,
        "name" to view.want.name,
        "photoUrl" to view.want.photoPath?.takeIf { it.isNotBlank() }?.let { "/media/$it" },
        "memberCount" to view.want.memberCount,
        "joined" to view.joined,
        "members" to view.members.map { member ->
            mapOf(
                "id" to member.id,
                "name" to member.name,
                "photoUrl" to member.profilePhotoPath?.let { "/api/users/${member.id}/photo" },
                "location" to member.location,
                "intro" to member.intro,
                "joinedAt" to member.joinedAt,
            )
        },
    )
    val translations = view.want.translations ?: return payload
    return payload + (
        "translations" to mapOf(
            "status" to translations.status,
            "en" to translations.locales["en"].orEmpty(),
            "vi" to translations.locales["vi"].orEmpty(),
        )
    )
}

private fun roomPayload(view: quest.saigon.town.RoomView): Map<String, Any?> {
    val room = view.room
    val payload = mapOf(
        "id" to room.id,
        "name" to room.name,
        "description" to room.description,
        "createdBy" to room.createdBy,
        "createdAt" to room.createdAt,
        "photoUrl" to room.photoPath?.takeIf { it.isNotBlank() }?.let { "/media/$it" },
        "photoBlocked" to room.photoBlocked,
        "memberCount" to room.memberCount,
        "locationName" to room.locationName,
        "placeId" to room.placeId,
        "locationId" to room.locationId,
        "joined" to view.joined,
        "members" to view.members.map { member ->
            mapOf(
                "id" to member.id,
                "name" to member.name,
                "userName" to member.userName,
                "photoUrl" to member.profilePhotoPath?.let { "/api/users/${member.id}/photo" },
                "location" to member.location,
                "intro" to member.intro,
                "joinedAt" to member.joinedAt,
            )
        },
        "actions" to view.actions.map { action ->
            val actionPayload = mapOf<String, Any?>(
                "id" to action.id,
                "roomId" to action.roomId,
                "text" to action.text,
                "createdAt" to action.createdAt,
            )
            action.translations?.let { translations ->
                actionPayload + (
                    "translations" to mapOf(
                        "status" to translations.status,
                        "en" to translations.locales["en"].orEmpty(),
                        "vi" to translations.locales["vi"].orEmpty(),
                    )
                )
            } ?: actionPayload
        },
    )
    val translations = room.translations ?: return payload
    return payload + (
        "translations" to mapOf(
            "status" to translations.status,
            "en" to translations.locales["en"].orEmpty(),
            "vi" to translations.locales["vi"].orEmpty(),
        )
    )
}

private fun memberPayload(member: quest.saigon.town.CommunityMember, includeLatestPost: Boolean = false) = mapOf(
    "id" to member.id,
    "name" to member.name,
    "photoUrl" to member.profilePhotoPath?.let { "/api/users/${member.id}/photo" },
    "location" to member.location,
    "intro" to member.intro,
    "joinedAt" to member.joinedAt,
) + if (includeLatestPost) {
    mapOf(
        "latestPostId" to member.latestPostId,
        "latestPostPhotoUrl" to member.latestPostPhotoPath?.let { "/media/$it" },
    )
} else {
    emptyMap()
}

private fun questionAnswerPayload(item: quest.saigon.town.QuestionAnswerItem) = mapOf(
    "id" to item.id,
    "userId" to item.userId,
    "name" to item.authorName,
    "photoUrl" to item.authorPhotoPath?.let { "/api/users/${item.userId}/photo" },
    "location" to item.authorLocation,
    "intro" to item.authorIntro,
    "text" to item.text,
    "createdAt" to item.createdAt,
)

private fun pollOptionPayload(option: quest.saigon.town.PollOptionView, includePhone: Boolean) = mapOf(
    "index" to option.index,
    "text" to option.text,
    "voteCount" to option.voteCount,
    "voted" to option.voted,
    "voters" to option.voters.map { attendeePayload(it, includePhone) },
)

private fun chatMemberPayload(member: ChatMemberView) = mapOf(
    "id" to member.id,
    "name" to member.name,
    "photoUrl" to member.profilePhotoPath?.let { "/api/users/${member.id}/photo" },
    "location" to member.location,
    "intro" to member.intro,
    "joinedAt" to member.joinedAt,
    "owner" to member.owner,
    "phone" to member.phone?.let { PhoneNumbers.display(it) },
    "zaloUrl" to member.phone?.let { PhoneNumbers.zaloUrl(it) },
)

private fun attendeePayload(member: quest.saigon.town.EventAttendee, includePhone: Boolean) = mapOf(
    "id" to member.id,
    "name" to member.name,
    "photoUrl" to member.profilePhotoPath?.let { "/api/users/${member.id}/photo" },
    "location" to member.location,
    "intro" to member.intro,
    "joinedAt" to member.joinedAt,
    "phone" to if (includePhone) member.phone?.let { PhoneNumbers.display(it) } else null,
    "zaloUrl" to if (includePhone) member.phone?.let { PhoneNumbers.zaloUrl(it) } else null,
)

private fun placePayload(place: quest.saigon.town.PlaceSuggestion) = mapOf(
    "id" to place.id,
    "name" to place.name,
    "address" to place.address,
    "placeId" to place.placeId,
    "lat" to place.lat,
    "lng" to place.lng,
    "postCount" to place.postCount,
    "recent" to place.recent,
    "photoUrl" to place.photoPath?.takeIf { it.isNotBlank() }?.let { "/media/$it" },
    "googlePhotoUrl" to place.googlePhotoName?.takeIf(::isGooglePlacePhotoName)?.let {
        "/api/places/photo?name=${URLEncoder.encode(it, StandardCharsets.UTF_8)}"
    },
    "category" to place.category,
    "custom" to place.custom,
    "hasActivities" to place.hasActivities,
    "activityCount" to place.activityCount,
    "activityEmojis" to place.activityEmojis,
)

private fun commentPayload(item: CommentItem) = mapOf(
    "id" to item.id,
    "postId" to item.postId,
    "userId" to item.userId,
    "authorName" to item.authorName,
    "authorPhotoUrl" to item.authorPhotoPath?.let { "/api/users/${item.userId}/photo" },
    "authorLocation" to item.authorLocation,
    "authorIntro" to item.authorIntro,
    "text" to item.text,
    "createdAt" to item.createdAt,
    "replyToAuthorName" to item.replyToAuthorName,
    "replyToText" to item.replyToText,
    "postText" to item.postText,
)

private fun updatePayload(item: UpdateItem) = mapOf(
    "id" to item.id,
    "targetType" to item.targetType,
    "targetKey" to item.targetKey,
    "userId" to item.userId,
    "authorName" to item.authorName,
    "authorPhotoUrl" to item.authorPhotoPath?.let { "/api/users/${item.userId}/photo" },
    "text" to item.text,
    "createdAt" to item.createdAt,
)

private fun adminUserPayload(item: AdminUser) = mapOf(
    "id" to item.id,
    "name" to item.name,
    "intro" to item.intro,
    "photoUrl" to item.profilePhotoPath?.let { "/api/users/${item.id}/photo" },
    "createdAt" to item.createdAt,
    "postCount" to item.postCount,
    "paused" to item.paused,
)

private fun adminPostPayload(item: AdminPost) = mapOf(
    "id" to item.id,
    "authorId" to item.authorId,
    "authorName" to item.authorName,
    "authorPhotoUrl" to item.authorPhotoPath?.let { "/api/users/${item.authorId}/photo" },
    "message" to item.message,
    "location" to item.location,
    "photoUrl" to "/media/${item.photoPath}",
    "avatarUrl" to item.avatarPath?.let { "/media/$it" },
    "createdAt" to item.createdAt,
    "views" to item.views,
    "replyClicks" to item.replyClicks,
    "shareClicks" to item.shareClicks,
    "musicName" to item.musicName,
)

private fun featurePayload(item: FeatureSuggestionView) = mapOf(
    "id" to item.id,
    "text" to item.text,
    "voteCount" to item.voteCount,
    "voted" to item.voted,
    "resolved" to item.resolved,
    "createdAt" to item.createdAt,
)

private fun ownedPostPayload(item: OwnedPost) = mapOf(
    "id" to item.id,
    "message" to item.message,
    "location" to item.location,
    "photoUrl" to "/media/${item.photoPath}",
    "avatarUrl" to item.avatarPath?.let { "/media/$it" },
    "createdAt" to item.createdAt,
    "views" to item.views,
    "replyClicks" to item.replyClicks,
    "shareClicks" to item.shareClicks,
    "musicName" to item.musicName,
    "communityId" to item.communityId,
    "communityName" to item.communityName,
    "communityEmoji" to item.communityEmoji,
    "communityOnly" to item.communityOnly,
)

private fun cleanName(raw: String): String? {
    val name = raw.trim().replace(Regex("\\s+"), " ")
    if (name.length !in 1..Limits.NAME_MAX) return null
    if (name.any { it.isISOControl() }) return null
    return name
}

private fun formatCheckInTime(untilAt: Long): String =
    DateTimeFormatter.ofPattern("HH:mm")
        .withZone(ZoneId.of("Asia/Ho_Chi_Minh"))
        .format(Instant.ofEpochMilli(untilAt))

private fun cleanUserLocationName(raw: String): String? {
    val name = raw.trim().replace(Regex("\\s+"), " ")
    if (name.length !in 1..Limits.LOCATION_MAX) return null
    if (name.any { it.isISOControl() }) return null
    return name
}

private fun cleanPushEndpoint(raw: String): String? {
    val endpoint = raw.trim()
    if (endpoint.length !in 8..Limits.PUSH_ENDPOINT_MAX) return null
    if (!endpoint.startsWith("https://") && !endpoint.startsWith("http://")) return null
    if (endpoint.any { it.isISOControl() || it.isWhitespace() }) return null
    return endpoint
}

private fun cleanPushKey(raw: String): String? {
    val key = raw.trim()
    if (key.length !in 8..256) return null
    if (key.any { !it.isLetterOrDigit() && it != '-' && it != '_' && it != '+' && it != '/' && it != '=' }) return null
    return key
}

private fun cleanFcmToken(raw: String): String? {
    val token = raw.trim()
    if (token.length !in 16..4096) return null
    if (token.any { it.isISOControl() || it.isWhitespace() }) return null
    return token
}

private fun cleanPlaceId(raw: String): String? {
    val id = raw.trim()
    if (id.isEmpty()) return null
    if (id.length > Limits.PLACE_ID_MAX) return null
    if (id.any { !it.isLetterOrDigit() && it != '_' && it != '-' }) return null
    return id
}

private fun cleanLocationId(raw: String): String? {
    val id = raw.trim()
    if (id.isEmpty()) return null
    if (id.length > 128) return null
    if (id.any { it.isISOControl() }) return null
    return id
}

private fun parseEpoch(raw: String): Long? =
    raw.trim().toLongOrNull()?.takeIf { it > 0 }

private fun parseCoord(raw: String): Double? =
    raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() }

private fun parseActivitySchedule(body: JsonNode): List<ActivityScheduleSlot> {
    val schedule = body.path("schedule")
    if (!schedule.isArray) return emptyList()
    return schedule.map { slot ->
        ActivityScheduleSlot(
            dayOfWeek = slot.path("dayOfWeek").asInt(0),
            startMinutes = slot.path("startMinutes").asInt(-1),
            endMinutes = slot.path("endMinutes").asInt(-1),
        )
    }
}

private fun parseActivityTranslations(body: JsonNode): Map<String, Map<String, String>>? {
    val translations = body.path("translations")
    if (translations.isMissingNode || translations.isNull) return null
    if (!translations.isObject) return emptyMap()
    return TranslationService.LOCALES.associateWith { locale ->
        val values = translations.path(locale)
        if (!values.isObject) return@associateWith emptyMap()
        listOf("name", "description").mapNotNull { field ->
            values.path(field).takeIf { it.isTextual }?.asText()?.let { field to it }
        }.toMap()
    }
}

private fun parseUserIds(body: JsonNode): List<String> {
    val ids = body.path("userIds")
    if (!ids.isArray) return emptyList()
    return ids.map { it.asText("").trim() }.filter { it.isNotBlank() }
}

private fun parsePrefList(body: JsonNode, key: String): List<String> {
    val arr = body.path(key)
    if (!arr.isArray) return emptyList()
    return arr.map { it.asText("").trim() }.filter { it.isNotBlank() }.distinct().take(Limits.USER_PREFS_MAX)
}

private fun parseActionIds(body: JsonNode): List<String> {
    val ids = body.path("actionIds")
    if (!ids.isArray) return emptyList()
    return ids.map { it.asText("").trim() }.filter { it.isNotBlank() }
}

private fun jsonBool(body: JsonNode, field: String, default: Boolean): Boolean {
    val node = body.path(field)
    if (node.isMissingNode || node.isNull) return default
    if (node.isBoolean) return node.asBoolean()
    if (node.isNumber) return node.asInt() != 0
    return when (node.asText("").trim().lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> default
    }
}

private fun jsonDouble(body: JsonNode, field: String): Double? {
    val node = body.path(field)
    if (node.isMissingNode || node.isNull) return null
    val value = if (node.isNumber) node.asDouble() else node.asText("").toDoubleOrNull()
    return value?.takeIf { it.isFinite() }
}

private fun parseLatitude(raw: String): Double? = parseCoord(raw)?.takeIf { it in -90.0..90.0 }

private fun parseLongitude(raw: String): Double? = parseCoord(raw)?.takeIf { it in -180.0..180.0 }

private fun parseVnd(raw: String): Long? {
    val cleaned = raw.trim()
        .replace("đ", "", ignoreCase = true)
        .replace("₫", "")
        .replace("vnd", "", ignoreCase = true)
        .replace(Regex("[.,\\s]"), "")
    if (cleaned.isEmpty()) return null
    val value = cleaned.toLongOrNull() ?: throw TownException("invalid_event_price")
    if (value < 0 || value > Limits.EVENT_PRICE_MAX) throw TownException("invalid_event_price")
    return value.takeIf { it > 0 }
}

private fun cleanIntro(raw: String): String? = cleanMultiline(raw, Limits.INTRO_MAX)

private fun cleanFeature(raw: String): String? = cleanMultiline(raw, Limits.FEATURE_MAX)

private fun cleanDescription(raw: String): String? = cleanMultiline(raw, Limits.COMMUNITY_DESCRIPTION_MAX)

private fun cleanLocationDescription(raw: String): String? = cleanMultiline(raw, Limits.LOCATION_DESCRIPTION_MAX)

private fun cleanMultiline(raw: String, max: Int): String? {
    val text = raw.replace("\r\n", "\n").trim()
    if (text.length > max) return null
    if (text.any { it.isISOControl() && it != '\n' }) return null
    return text
}

private fun clientIp(call: ApplicationCall, trustProxy: Boolean): String {
    if (trustProxy) {
        val forwarded = call.request.headers["X-Forwarded-For"]?.split(',')?.firstOrNull()?.trim()
        if (!forwarded.isNullOrBlank()) return forwarded
    }
    return call.request.local.remoteHost
}

private suspend fun ApplicationCall.fileBytes(field: String): ByteArray? = formParts().file(field)

private fun productPhotoPaths(services: TownServices, photos: List<ByteArray>): List<String> {
    if (photos.size > Limits.PHOTOS_MAX) throw TownException("too_many_photos")
    val paths = mutableListOf<String>()
    try {
        photos.forEach { photo ->
            paths += services.uploads.writeProduct(services.images.prepareProductPhoto(photo))
        }
    } catch (error: Exception) {
        paths.forEach(services.uploads::delete)
        throw error
    }
    return paths
}

private fun storeUserPhotos(
    services: TownServices,
    userId: String,
    photos: List<ByteArray>,
    activityId: String? = null,
    locationName: String? = null,
    placeId: String? = null,
    locationId: String? = null,
): List<UserPhotoRecord> {
    if (photos.isEmpty()) throw TownException("invalid_photo")
    if (photos.size > Limits.PHOTOS_MAX) throw TownException("too_many_photos")
    val records = mutableListOf<UserPhotoRecord>()
    val paths = mutableListOf<String>()
    try {
        photos.forEach { photo ->
            val jpeg = try {
                services.images.prepareChatPhoto(photo)
            } catch (_: Exception) {
                throw TownException("invalid_photo")
            }
            val path = services.uploads.writePhoto(jpeg)
            paths += path
            records += services.repo.insertUserPhoto(
                UserPhotoRecord(
                    id = "",
                    userId = userId,
                    photoPath = path,
                    createdAt = services.nextPhotoCreatedAt(),
                    activityId = activityId,
                    locationName = locationName,
                    placeId = placeId,
                    locationId = locationId,
                ),
            )
        }
    } catch (error: Exception) {
        records.forEach { services.repo.deleteUserPhoto(it.id) }
        paths.forEach(services.uploads::delete)
        throw error
    }
    return records
}

private fun userPhotoPayload(photo: UserPhotoRecord, viewer: UserRecord?, isAdmin: Boolean) = mapOf(
    "id" to photo.id,
    "url" to "/media/${photo.photoPath}",
    "userId" to photo.userId,
    "createdAt" to photo.createdAt,
    "canDelete" to (viewer != null && !viewer.paused && (viewer.id == photo.userId || isAdmin)),
)

private fun deletePostPhotos(services: TownServices, post: PostRecord) {
    services.uploads.delete(post.photoPath)
    post.extraPhotoPaths.forEach { services.uploads.delete(it) }
}

private suspend fun ApplicationCall.formParts(): FormParts {
    val text = mutableMapOf<String, String>()
    val files = mutableMapOf<String, MutableList<ByteArray>>()
    val multipart = receiveMultipart(formFieldLimit = 1024 * 1024)
    while (true) {
        val part = multipart.readPart() ?: break
        when (part) {
            is PartData.FormItem -> text[part.name.orEmpty()] = part.value
            is PartData.FileItem -> files.getOrPut(part.name.orEmpty()) { mutableListOf() }.add(readLimited(part))
            else -> Unit
        }
        part.release()
    }
    return FormParts(text, files)
}

private fun readLimited(part: PartData.FileItem): ByteArray {
    val output = ByteArrayOutputStream()
    part.provider().toInputStream().use { input ->
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_UPLOAD) throw TownException("too_large")
            output.write(buffer, 0, read)
        }
    }
    return output.toByteArray()
}

private class FormParts(
    private val text: Map<String, String>,
    private val files: Map<String, List<ByteArray>>,
) {
    fun text(name: String): String = text[name].orEmpty()
    fun file(name: String): ByteArray? = files[name]?.firstOrNull()
    fun files(name: String): List<ByteArray> = files[name].orEmpty()
}
