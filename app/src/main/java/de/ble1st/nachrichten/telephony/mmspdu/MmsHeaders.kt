package de.ble1st.nachrichten.telephony.mmspdu

/** Well-known Header-Feldnamen und PDU-Typen aus OMA-MMS-ENC-v1.3, Abschnitt 7.3/7.4 –
 * das ist die kleine, stabile Zahlentabelle, die praktisch jede MMS-Implementierung teilt. */
object MmsHeaders {
    const val FIELD_BCC = 0x01
    const val FIELD_CC = 0x02
    const val FIELD_CONTENT_LOCATION = 0x03
    const val FIELD_CONTENT_TYPE = 0x04
    const val FIELD_DATE = 0x05
    const val FIELD_FROM = 0x09
    const val FIELD_MESSAGE_ID = 0x0B
    const val FIELD_MESSAGE_TYPE = 0x0C
    const val FIELD_VERSION = 0x0D
    const val FIELD_MESSAGE_SIZE = 0x0E
    const val FIELD_SUBJECT = 0x16
    const val FIELD_TO = 0x17
    const val FIELD_TRANSACTION_ID = 0x18

    // Diese Werte sind bereits vollständige Short-Integer-Oktette (High-Bit gesetzt) und werden
    // deshalb direkt geschrieben/gelesen, NICHT nochmal durch WspCodec.shortInteger() kodiert.
    const val TYPE_SEND_REQ = 0x80
    const val TYPE_SEND_CONF = 0x81
    const val TYPE_NOTIFICATION_IND = 0x82
    const val TYPE_NOTIFYRESP_IND = 0x83
    const val TYPE_RETRIEVE_CONF = 0x84

    /** Version 1.2, bereits vollständig als Oktett kodiert (High-Nibble 1, Low-Nibble 2). */
    const val VERSION_1_2 = 0x92

    const val ADDRESS_INSERT_TOKEN = 0x81
    const val ADDRESS_PRESENT_TOKEN = 0x80
}
