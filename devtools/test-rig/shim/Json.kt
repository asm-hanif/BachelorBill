package kotlinx.serialization.json

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

class JsonBuilder { var ignoreUnknownKeys = false; var encodeDefaults = false }
fun Json(action: JsonBuilder.() -> Unit): Json = Json().also { JsonBuilder().action() }

/** Reflection based stand-in for kotlinx.serialization's Json (test rig only). */
open class Json {
    fun enc(v: Any?): String { val sb = StringBuilder(); write(v, sb); return sb.toString() }

    private fun write(v: Any?, sb: StringBuilder) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(v, sb)
            is Boolean, is Int, is Long -> sb.append(v.toString())
            is Map<*, *> -> { sb.append('{'); var f = true; for ((k, x) in v) { if (!f) sb.append(','); f = false; quote(k.toString(), sb); sb.append(':'); write(x, sb) }; sb.append('}') }
            is Collection<*> -> { sb.append('['); var f = true; for (x in v) { if (!f) sb.append(','); f = false; write(x, sb) }; sb.append(']') }
            else -> {
                val c = v::class
                val ctor = c.primaryConstructor ?: error("not a data class: $c")
                sb.append('{'); var f = true
                for (p in ctor.parameters) {
                    val prop = c.memberProperties.first { it.name == p.name }
                    prop.isAccessible = true
                    if (!f) sb.append(','); f = false
                    quote(p.name!!, sb); sb.append(':'); write(prop.getter.call(v), sb)
                }
                sb.append('}')
            }
        }
    }

    private fun quote(s: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in s) when (ch) {
            '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\n' -> sb.append("\\n"); '\r' -> sb.append("\\r"); '\t' -> sb.append("\\t")
            else -> if (ch < ' ') sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
        }
        sb.append('"')
    }

    fun dec(s: String, t: KType): Any? { val p = Parser(s); val tree = p.value(); return build(tree, t) }

    @Suppress("UNCHECKED_CAST")
    private fun build(x: Any?, t: KType): Any? {
        if (x == null) return null
        val k = t.classifier as KClass<*>
        return when (k) {
            String::class -> x as String
            Boolean::class -> x as Boolean
            Int::class -> (x as Number).toInt()
            Long::class -> (x as Number).toLong()
            List::class -> (x as List<Any?>).map { build(it, t.arguments[0].type!!) }
            Map::class -> (x as Map<String, Any?>).mapValues { build(it.value, t.arguments[1].type!!) }
            else -> {
                val m = x as Map<String, Any?>
                val ctor = k.primaryConstructor!!
                val args = HashMap<kotlin.reflect.KParameter, Any?>()
                for (p in ctor.parameters) {
                    if (m.containsKey(p.name)) args[p] = build(m[p.name], p.type)
                    else if (!p.isOptional) { if (p.type.isMarkedNullable) args[p] = null else throw IllegalArgumentException("missing ${p.name}") }
                }
                ctor.callBy(args)
            }
        }
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            return when (val c = s[i]) {
                '{' -> { i++; val m = LinkedHashMap<String, Any?>(); ws(); if (s[i] == '}') { i++; return m }
                    while (true) { ws(); val k = str(); ws(); i++; m[k] = value(); ws(); if (s[i] == ',') { i++; continue }; i++; break }; m }
                '[' -> { i++; val l = ArrayList<Any?>(); ws(); if (s[i] == ']') { i++; return l }
                    while (true) { l.add(value()); ws(); if (s[i] == ',') { i++; continue }; i++; break }; l }
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++; val n = s.substring(st, i); if (n.contains('.') || n.contains('e') || n.contains('E')) n.toDouble() else n.toLong() }
            }
        }
        fun str(): String {
            val sb = StringBuilder(); i++
            while (s[i] != '"') {
                if (s[i] == '\\') { i++; when (s[i]) { 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); 'u' -> { sb.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }; else -> sb.append(s[i]) } }
                else sb.append(s[i])
                i++
            }
            i++; return sb.toString()
        }
    }
}
