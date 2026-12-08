package android.content
import java.io.File
open class Context(val filesDir: File, val devId: String) {
    companion object { const val CONNECTIVITY_SERVICE = "connectivity" }
    fun getSystemService(name: String): Any? = if (name == CONNECTIVITY_SERVICE) android.net.ConnectivityManager(devId) else null
}
