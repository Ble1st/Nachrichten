package de.ble1st.nachrichten.launch

import java.io.ByteArrayOutputStream

/** Was ein eingehender Intent in der UI auslösen soll. Wird von [de.ble1st.nachrichten.MainActivity]
 * aus dem Intent gebaut und von `AppNavHost` genau einmal abgearbeitet. */
sealed interface LaunchRequest {
    /** Konversation öffnen (Benachrichtigung, Konversations-Verknüpfung). */
    data class OpenThread(val threadId: Long) : LaunchRequest

    /** Neue Nachricht vorbereiten (SENDTO sms:/smsto:/mms:/mmsto:, SEND text/plain). Es wird NIE
     * automatisch gesendet – fremde Apps dürfen nur vorbefüllen, abschicken muss der Nutzer selbst. */
    data class Compose(val recipients: List<String>, val body: String) : LaunchRequest
}

/**
 * Reines Kotlin ohne Android-Klassen, damit das Parsen der von fremden Apps gelieferten Daten als
 * JVM-Unit-Test prüfbar ist. Die Activity reicht nur Schema, *kodierten* scheme-specific part und
 * Extras herein.
 *
 * Kodiert statt dekodiert, weil `Uri.getSchemeSpecificPart()` Prozent-Escapes bereits auflöst: ein
 * im Text kodiertes `%26` („&“) oder `%3F` („?“) würde danach die Aufteilung in Empfänger/Parameter
 * verfälschen. Dekodiert wird hier selbst – bewusst NICHT mit `URLDecoder`, der `+` zu einem
 * Leerzeichen macht und damit jede internationale Nummer („+49…“) zerstören würde (RFC 5724 kennt
 * diese Formular-Regel nicht).
 */
object ComposeIntentParser {
    /** Obergrenzen gegen Missbrauch durch fremde Apps (riesige Empfängerlisten/Texte im Eingabefeld). */
    const val MAX_RECIPIENTS = 20
    const val MAX_BODY_CHARS = 5_000

    val SMS_SCHEMES = setOf("sms", "smsto", "mms", "mmsto")

    /** SENDTO mit sms:-artiger URI. `null`, wenn das Schema nicht passt. */
    fun fromSendTo(scheme: String?, encodedSchemeSpecificPart: String?, extraSmsBody: String?, extraText: String?): LaunchRequest.Compose? {
        val normalizedScheme = scheme?.lowercase() ?: return null
        if (normalizedScheme !in SMS_SCHEMES) return null
        val (recipients, uriBody) = parseSmsSchemeSpecificPart(encodedSchemeSpecificPart.orEmpty())
        val body = sequenceOf(uriBody, extraSmsBody, extraText).firstOrNull { !it.isNullOrEmpty() }.orEmpty()
        return LaunchRequest.Compose(recipients, body.take(MAX_BODY_CHARS))
    }

    /** SEND text/plain: nur Text, Empfänger wählt der Nutzer. `null` ohne Text. */
    fun fromSend(extraText: String?): LaunchRequest.Compose? {
        if (extraText.isNullOrBlank()) return null
        return LaunchRequest.Compose(emptyList(), extraText.take(MAX_BODY_CHARS))
    }

    /**
     * Zerlegt z. B. `+4917012345,0301234?body=Hallo%20Welt` in Empfänger und Text (RFC 5724).
     * Toleriert die verbreitete Form `sms://+49…` und `;` als Trenner.
     */
    fun parseSmsSchemeSpecificPart(encoded: String): Pair<List<String>, String?> {
        val withoutAuthority = encoded.removePrefix("//")
        val recipientsPart = withoutAuthority.substringBefore('?')
        val query = withoutAuthority.substringAfter('?', missingDelimiterValue = "")

        val recipients = percentDecode(recipientsPart)
            .split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_RECIPIENTS)

        val body = query.split('&')
            .map { it.substringBefore('=') to it.substringAfter('=', missingDelimiterValue = "") }
            .firstOrNull { (name, _) -> name.equals("body", ignoreCase = true) }
            ?.second
            ?.let(::percentDecode)

        return recipients to body
    }

    /** Prozent-Dekodierung als UTF-8. Ungültige Escapes bleiben wörtlich stehen statt zu werfen. */
    fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val out = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '%' && i + 2 <= value.lastIndex) {
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            // Unkodierte Abschnitte am Stück übernehmen – so bleiben auch Surrogatpaare (Emoji) intakt.
            val next = value.indexOf('%', i + 1).let { if (it < 0) value.length else it }
            val bytes = value.substring(i, next).toByteArray(Charsets.UTF_8)
            out.write(bytes, 0, bytes.size)
            i = next
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/**
 * Entscheidet, ob ein „Konversation öffnen“-Auftrag angenommen wird. MainActivity ist exportiert
 * (Launcher, SENDTO/SEND) – früher konnte deshalb jede fremde App per Extra eine beliebige
 * Unterhaltung auf den Bildschirm holen. Angenommen wird die Thread-ID jetzt nur noch, wenn der
 * Intent über den NICHT exportierten Alias [OPEN_THREAD_ALIAS] kam: Den können nur diese App selbst
 * (Benachrichtigungs-PendingIntent) und das System im Namen dieser App (Konversations-Verknüpfung,
 * die der Launcher mit der Identität des veröffentlichenden Pakets startet) adressieren.
 *
 * Reines Kotlin, damit die Entscheidung als JVM-Unit-Test prüfbar ist.
 */
object ThreadLaunchPolicy {
    /** Voll qualifizierter Klassenname des `<activity-alias>` im Manifest. */
    const val OPEN_THREAD_ALIAS = "de.ble1st.nachrichten.OpenThreadAlias"

    sealed interface Decision {
        data class Accept(val threadId: Long) : Decision
        /** Kein Thread-Extra vorhanden – der Intent ist dann ein normaler Start/SENDTO/SEND. */
        data object NoThread : Decision
        /** Thread-Extra kam über einen fremden bzw. exportierten Einstieg und wird verworfen. */
        data class Rejected(val componentClassName: String?) : Decision
    }

    fun decide(componentClassName: String?, threadIdExtra: Long?): Decision {
        if (threadIdExtra == null || threadIdExtra < 0) return Decision.NoThread
        return if (componentClassName == OPEN_THREAD_ALIAS) {
            Decision.Accept(threadIdExtra)
        } else {
            Decision.Rejected(componentClassName)
        }
    }
}
