package world.thearchive.wdl.gui.config

import kotlin.reflect.KMutableProperty0

internal class DirtyState {
    private val staged: MutableMap<KMutableProperty0<*>, Any?> = mutableMapOf()

    val size: Int get() = staged.size

    fun isEmpty(): Boolean = staged.isEmpty()

    fun isNotEmpty(): Boolean = staged.isNotEmpty()

    fun has(binding: KMutableProperty0<*>): Boolean = staged.containsKey(binding)

    fun get(binding: KMutableProperty0<*>): Any? = staged[binding]

    fun <T> getAs(binding: KMutableProperty0<T>): T? {
        // The specification contract guarantees set() only stores values of the
        // binding's declared type; the cast is checked by that invariant,
        // not by the type system here. Callers that need the Kotlin-typed
        // value route through this overload rather than the Any? get().
        @Suppress("UNCHECKED_CAST")
        return staged[binding] as T?
    }

    fun set(
        binding: KMutableProperty0<*>,
        value: Any?,
    ) {
        staged[binding] = value
    }

    fun clear(binding: KMutableProperty0<*>) {
        staged.remove(binding)
    }

    fun clearAll() {
        staged.clear()
    }

    fun commitTo() {
        for ((binding, value) in staged) {
            // KMutableProperty0<*>.setter accepts Any?, and each stored value
            // originates from a set(binding, value) call that the caller
            // typed against the binding's declared type. The unchecked-cast
            // suppression rides the same invariant getAs relies on.
            @Suppress("UNCHECKED_CAST")
            (binding as KMutableProperty0<Any?>).set(value)
        }
        staged.clear()
    }
}
