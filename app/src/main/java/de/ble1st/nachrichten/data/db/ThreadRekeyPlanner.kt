package de.ble1st.nachrichten.data.db

import de.ble1st.nachrichten.data.address.AddressKeys

data class RekeyThread(val id: Long, val participants: String, val displayName: String, val unreadCount: Int)

data class RekeyMessage(val id: Long, val threadId: Long, val address: String)

data class PlannedThread(val existingId: Long?, val participants: String, val displayName: String, val unreadCount: Int)

data class ThreadRekeyPlan(
    val threads: List<PlannedThread>,
    /** Nachrichten-ID → Index in [threads]. */
    val messageTargets: Map<Long, Int>,
    val deleteThreadIds: Set<Long>,
)

/**
 * Plant die Neuzuordnung für Migration 2→3. Die alte Normalisierung hat alle alphanumerischen
 * Absender auf "" abgebildet (ein gemeinsamer Thread für "DHL", "PayPal" …) und "+49170…"/"0170…"
 * als verschiedene Threads geführt. Jede Nachricht wird deshalb anhand ihrer eigenen gespeicherten
 * Adresse neu einsortiert; lose gleiche Nummern werden zusammengeführt. Platzhalter-Threads für
 * noch nicht geladene MMS bleiben unangetastet.
 */
object ThreadRekeyPlanner {
    fun plan(threads: List<RekeyThread>, messages: List<RekeyMessage>, key: (String) -> String): ThreadRekeyPlan {
        val active = threads.filterNot { it.participants.startsWith(AddressKeys.PENDING_PREFIX) }
        val activeById = active.associateBy { it.id }

        val threadKey = active.associate { thread ->
            thread.id to AddressKeys.participantsKey(AddressKeys.splitParticipants(thread.participants).map(key))
        }
        val activeMessages = messages.filter { it.threadId in activeById }
        val messageKey = activeMessages.associate { message ->
            val ownThreadKey = threadKey.getValue(message.threadId)
            val isGroup = AddressKeys.splitParticipants(ownThreadKey).size > 1
            val fromAddress = if (isGroup) "" else key(message.address)
            message.id to fromAddress.ifEmpty { ownThreadKey }
        }

        val representatives = ArrayList<String>()
        val representativeOf = HashMap<String, String>()
        (messageKey.values + threadKey.values)
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedWith(compareByDescending<String> { it.startsWith("+") }.thenByDescending { it.length }.thenBy { it })
            .forEach { candidate ->
                val representative = representatives.firstOrNull { AddressKeys.sameParticipantsLoosely(it, candidate) }
                    ?: candidate.also { representatives.add(it) }
                representativeOf[candidate] = representative
            }

        val planned = ArrayList<PlannedThread>()
        val indexOfRepresentative = HashMap<String, Int>()
        representatives.forEach { representative ->
            val sources = active
                .filter { threadKey.getValue(it.id).isNotEmpty() && representativeOf[threadKey.getValue(it.id)] == representative }
                .sortedBy { it.id }
            val survivor = sources.firstOrNull()
            planned.add(
                PlannedThread(
                    existingId = survivor?.id,
                    participants = representative,
                    displayName = survivor?.displayName?.takeIf { it.isNotBlank() } ?: representative,
                    unreadCount = sources.sumOf { it.unreadCount },
                ),
            )
            indexOfRepresentative[representative] = planned.lastIndex
        }

        val legacyIndex = HashMap<Long, Int>()
        val targets = HashMap<Long, Int>()
        activeMessages.forEach { message ->
            val messageThreadKey = messageKey.getValue(message.id)
            targets[message.id] = if (messageThreadKey.isNotEmpty()) {
                indexOfRepresentative.getValue(representativeOf.getValue(messageThreadKey))
            } else {
                legacyIndex.getOrPut(message.threadId) {
                    val legacy = activeById.getValue(message.threadId)
                    planned.add(PlannedThread(legacy.id, legacy.participants, legacy.displayName, legacy.unreadCount))
                    planned.lastIndex
                }
            }
        }

        val keptIds = planned.mapNotNull { it.existingId }.toSet()
        return ThreadRekeyPlan(
            threads = planned,
            messageTargets = targets,
            deleteThreadIds = active.map { it.id }.toSet() - keptIds,
        )
    }
}
