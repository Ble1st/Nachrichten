package de.ble1st.nachrichten.data.db

import androidx.room.TypeConverter

class Converters {
    @TypeConverter
    fun fromDirection(value: MessageDirection): String = value.name

    @TypeConverter
    fun toDirection(value: String): MessageDirection = MessageDirection.valueOf(value)

    @TypeConverter
    fun fromStatus(value: MessageStatus): String = value.name

    @TypeConverter
    fun toStatus(value: String): MessageStatus = MessageStatus.valueOf(value)

    @TypeConverter
    fun fromKind(value: MessageKind): String = value.name

    @TypeConverter
    fun toKind(value: String): MessageKind = MessageKind.valueOf(value)
}
