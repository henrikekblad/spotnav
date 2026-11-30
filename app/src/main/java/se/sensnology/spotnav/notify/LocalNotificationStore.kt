package se.sensnology.spotnav.notify

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import se.sensnology.spotnav.app.KeyValueStore
import se.sensnology.spotnav.app.SharedPreferencesKeyValueStore
import se.sensnology.spotnav.ha.settings.NotificationEvent
import java.time.Instant

/**
 * This phone's own notifications (without the Companion app): whether they are on, which events, and
 * per charger profile the last snapshot and when each kind was last posted. Off by default.
 */
internal class LocalNotificationStore(private val store: KeyValueStore) {
    var enabled: Boolean
        get() = store.getString(ENABLED) == "true"
        set(value) = store.putString(ENABLED, value.toString())

    /** Whether a person ever turned this phone's own notifications on or off (an untouched phone has the defaults). */
    val chosen: Boolean
        get() = store.getString(ENABLED) != null

    /**
     * The chosen events; the defaults (stopped, at risk, complete, which car) until a person changes
     * them. A choice stored before the question which car is plugged in existed has it on, as Home
     * Assistant does with its own.
     */
    var events: Set<NotificationEvent>
        get() {
            val raw = store.getString(EVENTS) ?: return NotificationEvent.LOCAL_DEFAULTS.toSet()
            val chosen = runCatching {
                val list = JSONArray(raw)
                (0 until list.length()).mapNotNull { NotificationEvent.of(list.opt(it)) }.filter { it in NotificationEvent.LOCAL }.toSet()
            }.getOrDefault(NotificationEvent.LOCAL_DEFAULTS.toSet())
            return if (store.getString(EVENT_SET) == CURRENT_EVENT_SET) chosen else chosen + NotificationEvent.VEHICLE_IDENTIFY
        }
        set(value) {
            store.putString(EVENTS, JSONArray(NotificationEvent.LOCAL.filter { it in value }.map { it.wire }).toString())
            store.putString(EVENT_SET, CURRENT_EVENT_SET)
        }

    /** Whether one profile's Home Assistant was last read identifying cars (its question can be posted). */
    fun identifies(localId: String): Boolean = store.getString(IDENTIFIES + localId) == "true"

    /** Remember [identifies] for [localId]; whether it changed. */
    fun setIdentifies(localId: String, identifies: Boolean): Boolean {
        if (identifies(localId) == identifies) return false
        if (identifies) store.putString(IDENTIFIES + localId, "true") else store.remove(IDENTIFIES + localId)
        return true
    }

    /**
     * What a dashboard read for [localId] says of identification: [setIdentifies], and the first time any
     * Home Assistant is known to identify cars, the question added to the chosen events, since a choice
     * saved before then could not have it (it was not offered). Once offered, the choice stands. Whether
     * anything changed, so Home Assistant is registered again.
     */
    fun observeIdentifies(localId: String, identifies: Boolean): Boolean {
        val changed = setIdentifies(localId, identifies)
        if (!identifies || store.getString(IDENTIFY_OFFERED) == "true") return changed
        val before = events
        store.putString(IDENTIFY_OFFERED, "true")
        events = before + NotificationEvent.VEHICLE_IDENTIFY
        return true
    }

    /** The profiles of [localIds] whose Home Assistant identifies cars. */
    fun identifying(localIds: List<String>): Set<String> = localIds.filter { identifies(it) }.toSet()

    /** The question (its key, see [IdentifyNotice]) this phone shows for [localId], or `null` with none. */
    fun identifyPosted(localId: String): String? = store.getString(POSTED + localId)

    fun setIdentifyPosted(localId: String, key: String?) =
        if (key == null) store.remove(POSTED + localId) else store.putString(POSTED + localId, key)

    /** The "not ready in time" notice this phone shows for a site (its key, see [NotReadyNotice]), or `null` with none. */
    fun notReadyPosted(site: String): String? = store.getString(NOT_READY + site)

    fun setNotReadyPosted(site: String, key: String?) =
        if (key == null) store.remove(NOT_READY + site) else store.putString(NOT_READY + site, key)

    /** Whether this phone shows the pool season notice of one Home Assistant ([door], its address). */
    fun poolSeasonPosted(door: String): Boolean = store.getString(POOL_SEASON + door) == "true"

    fun setPoolSeasonPosted(door: String, posted: Boolean) =
        if (posted) store.putString(POOL_SEASON + door, "true") else store.remove(POOL_SEASON + door)

    /** The safety notices this phone shows for one Home Assistant ([door]): each case's key and when it was last posted (ms). */
    fun safetyPosted(door: String): Map<String, String> = SafetyNotifications.decode(store.getString(SAFETY + door))

    fun setSafetyPosted(door: String, posted: Map<String, String>) =
        if (posted.isEmpty()) store.remove(SAFETY + door) else store.putString(SAFETY + door, SafetyNotifications.encode(posted))

    fun snapshot(localId: String): NotificationSnapshot? =
        store.getString(SNAPSHOT + localId)?.let { raw -> runCatching { NotificationSnapshot.fromJson(JSONObject(raw)) }.getOrNull() }

    fun lastSent(localId: String): Map<NotificationEvent, Instant> {
        val raw = store.getString(SENT + localId) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            json.keys().asSequence().mapNotNull { key ->
                val event = NotificationEvent.of(key) ?: return@mapNotNull null
                val at = (json.opt(key) as? Number)?.toLong() ?: return@mapNotNull null
                event to Instant.ofEpochMilli(at)
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    fun remember(localId: String, snapshot: NotificationSnapshot, lastSent: Map<NotificationEvent, Instant>) {
        store.putString(SNAPSHOT + localId, snapshot.toJson().toString())
        store.putString(SENT + localId, JSONObject().apply {
            lastSent.forEach { (event, at) -> put(event.wire, at.toEpochMilli()) }
        }.toString())
    }

    /** Forget one profile's snapshot: a profile paired again starts from a fresh baseline. */
    fun forget(localId: String) {
        store.remove(SNAPSHOT + localId)
        store.remove(SENT + localId)
        store.remove(IDENTIFIES + localId)
        store.remove(POSTED + localId)
    }

    companion object {
        private const val PREFS = "spotnav_local_notifications"
        private const val ENABLED = "enabled"
        private const val EVENTS = "events"
        private const val SNAPSHOT = "snapshot."
        private const val SENT = "sent."
        private const val IDENTIFIES = "identifies."
        private const val POSTED = "identify_posted."
        private const val NOT_READY = "not_ready_posted."
        private const val POOL_SEASON = "pool_season_posted."
        private const val SAFETY = "safety_posted."
        private const val EVENT_SET = "event_set"
        /** Set once the question which car is plugged in was first offered (see [observeIdentifies]). */
        private const val IDENTIFY_OFFERED = "identify_offered"
        /** The events a stored choice was made among: 2 has the question which car is plugged in. */
        private const val CURRENT_EVENT_SET = "2"

        fun forContext(context: Context): LocalNotificationStore =
            LocalNotificationStore(SharedPreferencesKeyValueStore(context.applicationContext, PREFS))
    }
}
