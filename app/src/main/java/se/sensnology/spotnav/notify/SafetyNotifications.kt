package se.sensnology.spotnav.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import org.json.JSONObject
import se.sensnology.spotnav.R
import se.sensnology.spotnav.ha.client.PhoneNotifications
import se.sensnology.spotnav.ha.heat.Heat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * A protection of the home that Home Assistant cannot verify (SpotNav 3.0's safety notices), as the heat page's notes
 * carry it: `{code: "safety", params: {case, key, title, message, since, urgent}}`, the words already in Home
 * Assistant's language. [key] tells two of one [case] apart.
 */
internal data class SafetyCase(val case: String, val key: String, val title: String, val message: String, val urgent: Boolean) {
    companion object {
        const val NOTE = "safety"
        private const val CHARGER_UNREAD = "charger_unread"

        /** The cases among [notes]; a note without its key or its words is left out. Also a case this app cannot name. */
        fun of(notes: List<Heat.Note>): List<SafetyCase> = notes.filter { it.code == NOTE }.mapNotNull { note ->
            val case = note.params["case"] as? String ?: return@mapNotNull null
            val key = (note.params["key"] as? String)?.takeIf { it.isNotEmpty() } ?: case
            val message = (note.params["message"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SafetyCase(case, key, (note.params["title"] as? String).orEmpty(), message, note.params["urgent"] == true)
        }

        /**
         * The cases this phone is told: all of them, but a charger's only where the phone follows that charger (its key
         * is `charger_unread:<Home Assistant's id of the charger>`).
         */
        fun told(cases: List<SafetyCase>, answer: PhoneNotifications): List<SafetyCase> = cases.filter { item ->
            item.case != CHARGER_UNREAD || answer.follows(item.key.substringAfter(':', "").takeIf { it.isNotEmpty() })
        }
    }
}

/**
 * When this phone's own safety notices are posted, posted again or taken off, as Home Assistant does it for a
 * Companion phone: once when a case begins, again once a day while it lasts, taken off when it is gone from the notes
 * or the phone no longer wants the event; a case that is not urgent is not posted between 22:00 and 07:00 (told at the
 * first check after). Pure: [posted] is when each case was last posted, by its key.
 */
internal object SafetyNotice {
    data class Step(val post: List<SafetyCase>, val retire: List<String>)

    const val REMIND_MS = 24 * 60 * 60 * 1000L

    fun step(cases: List<SafetyCase>, chosen: Boolean, posted: Map<String, Long>, now: Instant, zone: ZoneId): Step {
        val standing = if (chosen) cases.distinctBy { it.key } else emptyList()
        val keys = standing.map { it.key }.toSet()
        val clock = now.atZone(zone).toLocalTime()
        val quiet = clock >= QUIET_FROM || clock < QUIET_UNTIL
        val post = standing.filter { item ->
            val at = posted[item.key]
            val due = at == null || now.toEpochMilli() - at >= REMIND_MS || now.toEpochMilli() < at
            due && (item.urgent || !quiet)
        }
        return Step(post, posted.keys.filter { it !in keys })
    }

    private val QUIET_FROM: LocalTime = LocalTime.of(22, 0)
    private val QUIET_UNTIL: LocalTime = LocalTime.of(7, 0)
}

/**
 * The safety notices as this phone's own notifications (`safety`, Home Assistant's choice for this phone): each case's
 * title and message as Home Assistant words them, in the alerts channel; a tap opens the app. One set per Home
 * Assistant ([PhoneDoor]).
 */
internal object SafetyNotifications {
    private const val TAG = "SpotNavNotify"
    private const val ID = 13_080

    private fun tag(door: String, key: String) = "safety:$door:$key"

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** One check's read of [door]'s cases ([cases], none when not [chosen]): post, post again or take off. */
    fun follow(context: Context, store: LocalNotificationStore, door: PhoneDoor, cases: List<SafetyCase>, chosen: Boolean, zone: ZoneId, now: Instant = Instant.now()) {
        val posted = store.safetyPosted(door.key).toMutableMap()
        val step = SafetyNotice.step(cases, chosen, posted, now, zone)
        step.retire.forEach { key ->
            manager(context).cancel(tag(door.key, key), ID)
            posted.remove(key)
        }
        if (step.post.isNotEmpty() && LocalNotifications.allowed(context)) {
            step.post.forEach { item -> if (post(context, door.key, item)) posted[item.key] = now.toEpochMilli() }
        }
        store.setSafetyPosted(door.key, posted)
    }

    private fun post(context: Context, door: String, item: SafetyCase): Boolean {
        LocalNotifications.ensureChannels(context)
        val title = item.title.ifBlank { se.sensnology.spotnav.app.AppLanguageSettings.text(context, R.string.notify_safety_title) }
        val notification = Notification.Builder(context, LocalNotifications.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_spotnav_monochrome)
            .setContentTitle(title)
            .setContentText(item.message)
            .setStyle(Notification.BigTextStyle().bigText(item.message))
            .setContentIntent(LocalNotifications.openApp(context))
            .setAutoCancel(true)
            .build()
        return try {
            manager(context).notify(tag(door, item.key), ID, notification)
            true
        } catch (denied: SecurityException) {
            Log.w(TAG, "Notifications are not allowed")
            false
        }
    }

    /** The kept map of one Home Assistant's posted cases (`key -> when, ms`), as text and back; anything else reads as none. */
    fun encode(posted: Map<String, Long>): String = JSONObject().apply { posted.forEach { (key, at) -> put(key, at) } }.toString()

    fun decode(raw: String?): Map<String, Long> = runCatching {
        val json = JSONObject(raw ?: return emptyMap())
        json.keys().asSequence().mapNotNull { key -> (json.opt(key) as? Number)?.let { key to it.toLong() } }.toMap()
    }.getOrDefault(emptyMap())
}
