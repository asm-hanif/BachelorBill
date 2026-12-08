package kotlinx.serialization

import kotlinx.serialization.json.Json
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.full.memberProperties
import kotlin.reflect.typeOf

@Target(AnnotationTarget.CLASS) annotation class Serializable

inline fun <reified T> Json.encodeToString(value: T): String = this.enc(value)
@Suppress("UNCHECKED_CAST")
inline fun <reified T> Json.decodeFromString(s: String): T = this.dec(s, typeOf<T>()) as T
