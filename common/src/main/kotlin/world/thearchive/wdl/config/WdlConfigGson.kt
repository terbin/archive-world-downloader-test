package world.thearchive.wdl.config

import com.google.gson.FieldNamingPolicy
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

// The snake_case naming policy matches the wire schema of config/wdl.json so
// camelCase Kotlin properties (autoDownload, captureBarColor, ...) serialize
// as the snake_case keys readers expect on disk.
//
// Lives in its own file so test code can import wdlConfigGson without
// dragging in WdlConfigStore's eager initializer (which calls
// mc.gameDirectory).
internal val wdlConfigGson: Gson =
    GsonBuilder()
        .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
        .setPrettyPrinting()
        .registerTypeAdapterFactory(WdlEnumAdapterFactory)
        .create()

// Gson's default enum adapter maps unknown names to null and reflectively
// writes the null into the Kotlin non-nullable field, which then NPEs the
// settings screen on the next render frame. Throwing JsonParseException here
// surfaces the bad value at parse time so WdlConfigStore.load() can fall
// back to defaults instead of crashing later.
private object WdlEnumAdapterFactory : TypeAdapterFactory {
    override fun <T : Any?> create(
        gson: Gson,
        type: TypeToken<T>,
    ): TypeAdapter<T>? {
        val raw = type.rawType
        if (!raw.isEnum) return null
        // reason: Gson's TypeAdapterFactory erases T; raw.isEnum above guarantees
        // every constant subtypes Enum<*>, so the cast is invariant-preserving.
        @Suppress("UNCHECKED_CAST")
        val byName = (raw.enumConstants as Array<Enum<*>>).associateBy { it.name }
        // reason: same erasure: this adapter handles Enum<*> at runtime, so the
        // cast bridges back to the TypeAdapter<T> signature Gson asked for.
        @Suppress("UNCHECKED_CAST")
        return object : TypeAdapter<Enum<*>>() {
            override fun write(
                out: JsonWriter,
                value: Enum<*>,
            ) {
                out.value(value.name)
            }

            override fun read(reader: JsonReader): Enum<*> {
                val name = reader.nextString()
                return byName[name] ?: throw JsonParseException(
                    "Unknown enum value '$name' for ${raw.simpleName}",
                )
            }
        }.nullSafe() as TypeAdapter<T>
    }
}
