package android.util
object Log {
    @JvmStatic fun e(tag: String, msg: String, t: Throwable? = null): Int { println("  [log.e] $tag: $msg"); return 0 }
    @JvmStatic fun w(tag: String, msg: String): Int { println("  [log.w] $tag: $msg"); return 0 }
}
