import fake.Cloud
import fake.PhoneApi
import java.io.File
import java.net.URLClassLoader

var passed = 0
val failures = ArrayList<String>()
fun check(name: String, ok: Boolean) { if (ok) { passed++; println("  ok    $name") } else { failures.add(name); println("  FAIL  $name") } }
fun eventually(name: String, ms: Long = 6000, c: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { try { if (c()) { passed++; println("  ok    $name"); return true } } catch (_: Throwable) {}; Thread.sleep(20) }
    failures.add(name); println("  FAIL  $name"); return false
}
fun never(name: String, ms: Long = 600, c: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (c()) { failures.add(name); println("  FAIL  $name"); return }; Thread.sleep(20) }
    passed++; println("  ok    $name")
}

val appJar = File("h2/out/app.jar").toURI().toURL()
fun phone(id: String, dir: File = File("/tmp/phones/$id-${System.nanoTime()}")): PhoneApi {
    dir.mkdirs()
    val cl = URLClassLoader(arrayOf(appJar), PhoneApi::class.java.classLoader)
    return Class.forName("phone.Phone", true, cl).getConstructor(String::class.java, File::class.java).newInstance(id, dir) as PhoneApi
}
fun scenario(name: String, body: () -> Unit) {
    println("\n== $name"); Cloud.reset()
    try { body() } catch (t: Throwable) { failures.add("$name crashed: $t"); println("  CRASH $t"); t.printStackTrace(System.out) }
    if (!name.startsWith("S6") && Cloud.rejected.isNotEmpty()) { failures.add("$name: server rejected writes ${Cloud.rejected}"); println("  FAIL  server rejected writes: ${Cloud.rejected}") }
    else if (!name.startsWith("S6")) { passed++; println("  ok    server rejected no write") }
}
fun groupDocs() = Cloud.serverDocs("groups_v2/")

fun main() {
    File("/tmp/phones").deleteRecursively()

    scenario("S1 your exact case: A creates, A logs out, B joins on the same phone, B logs out, A logs in") {
        val p = phone("p1")
        p.login("uA", "Alice")
        eventually("A (no groups yet) sees the welcome screen") { p.screen() == "Welcome" }
        p.createGroup("Flat 4B", "Alice")
        eventually("A is in the group (Main)") { p.screen() == "Main" }
        eventually("group data reached the cloud") { groupDocs() >= 7 }
        val code = p.activeCode()!!
        p.logout(true)
        check("logged out", p.screen() == "Auth")
        p.login("uB", "Bob")
        eventually("B has no groups: welcome screen") { p.screen() == "Welcome" }
        check("join accepted", p.joinGroup(code, "Bob"))
        eventually("B sees 'request sent' immediately") { p.screen() == "PendingApproval" || p.screen() == "WaitingForGroup" }
        eventually("B's request is in the cloud") { groupDocs() >= 8 }
        p.logout(true)
        p.login("uA", "Alice")
        eventually("A is logged in straight into the group (no 'Opening your group' dead end)") { p.screen() == "Main" }
        eventually("A sees Bob's request") { p.pendingRequests() == listOf("Bob") }
        check("A got a notification event for the request", p.events().any { it.startsWith("JoinRequest") })
        p.approve("Bob")
        p.logout(true)
        p.login("uB", "Bob")
        eventually("B is a member after the approval, automatically at login") { p.screen() == "Main" }
        check("B listed as approved", p.members().any { it.startsWith("Bob:APPROVED:on") })
        p.close()
    }

    scenario("S2 two phones, everything live: request arrives instantly, approval unlocks instantly") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice")
        eventually("data in cloud") { groupDocs() >= 7 }
        val code = a.activeCode()!!
        b.login("uB", "Bob")
        val t0 = System.currentTimeMillis()
        b.joinGroup(code, "Bob")
        eventually("A sees the request without doing anything") { a.pendingRequests() == listOf("Bob") }
        println("        (took ${System.currentTimeMillis() - t0} ms)")
        eventually("B shows 'waiting'") { b.screen() == "PendingApproval" }
        a.approve("Bob")
        eventually("B is inside instantly") { b.screen() == "Main" }
        a.postNotice("Rice finished")
        eventually("B sees A's notice") { b.notices() == listOf("Rice finished") }
        b.addMeal(1, 1, 1)
        eventually("meal saved for B") { b.myMealTotal() == 3 }
        a.close(); b.close()
    }

    scenario("S3 B joins with no internet and logs out at once; request is delivered when B logs in online") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("data in cloud") { groupDocs() >= 7 }
        val code = a.activeCode()!!
        b.login("uB", "Bob"); b.setOnline(false)
        b.joinGroup(code, "Bob")
        eventually("B shows 'request sent' even offline") { b.screen() == "WaitingForGroup" }
        b.logout(false)
        b.setOnline(true)
        never("nothing delivered while B is logged out") { a.pendingRequests().isNotEmpty() }
        b.login("uB", "Bob")
        eventually("request delivered after B logs in") { a.pendingRequests() == listOf("Bob") }
        a.close(); b.close()
    }

    scenario("S4 new phone / reinstall: approved account gets its group back by itself") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        b.login("uB", "Bob"); b.joinGroup(a.activeCode()!!, "Bob")
        eventually("request") { a.pendingRequests() == listOf("Bob") }; a.approve("Bob")
        eventually("B in") { b.screen() == "Main" }
        val fresh = phone("pnew")
        fresh.login("uB", "Bob")
        eventually("fresh phone: B's group restored, straight into Main") { fresh.screen() == "Main" }
        val freshA = phone("pnewA"); freshA.login("uA", "Alice")
        eventually("fresh phone: A is admin again and sees the group") { freshA.screen() == "Main" && freshA.members().any { it.startsWith("Alice:APPROVED:on:ADMIN") } }
        a.close(); b.close(); fresh.close(); freshA.close()
    }

    scenario("S5 one person in several groups; all come back after logout/login on a new phone") {
        val a = phone("pa"); val c = phone("pc"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat A", "Alice")
        c.login("uC", "Carol"); c.createGroup("Flat C", "Carol")
        eventually("both groups in cloud") { groupDocs() >= 14 }
        val ca = a.activeCode()!!; val cc = c.activeCode()!!
        b.login("uB", "Bob"); b.joinGroup(ca, "Bob"); b.joinGroup(cc, "Bob")
        eventually("A sees Bob") { a.pendingRequests() == listOf("Bob") }; a.approve("Bob")
        eventually("C sees Bob") { c.pendingRequests() == listOf("Bob") }; c.approve("Bob")
        eventually("B has both groups") { b.groupNames().toSet() == setOf("Flat A", "Flat C") }
        b.setActiveByName("Flat A"); eventually("B in Flat A") { b.screen() == "Main" }
        b.setActiveByName("Flat C"); eventually("B in Flat C") { b.screen() == "Main" }
        b.logout(true); b.login("uB", "Bob")
        eventually("after logout/login both groups still there") { b.groupNames().toSet() == setOf("Flat A", "Flat C") }
        val fresh = phone("pnew"); fresh.login("uB", "Bob")
        eventually("new phone: both groups restored") { fresh.groupNames().size == 2 }
        a.close(); b.close(); c.close(); fresh.close()
    }

    scenario("S6 group was created while the cloud rejected writes (rules not published); account switch must not lose it") {
        Cloud.denyAllWrites = true
        val p = phone("p1")
        p.login("uA", "Alice"); p.createGroup("Old group", "Alice")
        eventually("app reports the cloud problem") { p.syncError() != null }
        check("nothing in the cloud", groupDocs() == 0)
        val code = p.activeCode()!!
        p.logout(true); p.login("uB", "Bob"); p.logout(true)
        Cloud.denyAllWrites = false // rules fixed
        p.login("uA", "Alice")
        eventually("A's group is still on the phone (nothing was wiped)") { p.screen() == "Main" && p.groupNames() == listOf("Old group") }
        eventually("the group is uploaded after A logs in again") { groupDocs() >= 7 }
        val b = phone("pb"); b.login("uB", "Bob"); b.joinGroup(code, "Bob")
        eventually("now B's request reaches A") { p.pendingRequests() == listOf("Bob") }
        p.close(); b.close()
    }

    scenario("S7 app killed and reopened while waiting; approval arrives later") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        b.login("uB", "Bob"); b.joinGroup(a.activeCode()!!, "Bob")
        eventually("pending") { b.screen() == "PendingApproval" }
        b.restartApp()
        eventually("still waiting after restart") { b.screen() == "PendingApproval" }
        a.approve("Bob")
        eventually("unlocked after approval") { b.screen() == "Main" }
        b.restartApp()
        eventually("member after restart too") { b.screen() == "Main" }
        a.close(); b.close()
    }

    scenario("S8 declined request, and leaving a group") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        b.login("uB", "Bob"); b.joinGroup(a.activeCode()!!, "Bob")
        eventually("request") { a.pendingRequests() == listOf("Bob") }
        a.reject("Bob")
        eventually("B sees 'declined'") { b.screen() == "Rejected" }
        a.approve("Bob")
        eventually("approved after reconsideration") { b.screen() == "Main" }
        b.leave()
        eventually("B has no group on the phone") { b.screen() == "Welcome" }
        b.logout(true); b.login("uB", "Bob")
        never("group does not come back after leaving") { b.groupNames().isNotEmpty() }
        a.close(); b.close()
    }

    scenario("S9 a joiner uses a name that is already taken") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        b.login("uB", "Alice"); b.joinGroup(a.activeCode()!!, "Alice")
        eventually("request with the same name is not lost") { a.pendingRequests() == listOf("Alice") }
        a.approve("Alice")
        eventually("approved and renamed") { b.screen() == "Main" && a.members().any { it.startsWith("Alice (2):APPROVED") } }
        a.close(); b.close()
    }

    scenario("S10 data of an older app version is migrated and not lost") {
        val dir = File("/tmp/phones/legacy"); dir.deleteRecursively()
        val a = phone("pa", dir)
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        a.close()
        val root = File(dir, "bb2"); val acct = File(root, "acct/uA")
        acct.resolve("meta.json").copyTo(File(root, "meta.json"), true); acct.resolve("groups").copyRecursively(File(root, "groups"), true)
        File(root, "acct").deleteRecursively(); File(root, "last_uid").delete()
        val a2 = phone("pa2", dir)
        a2.login("uA", "Alice")
        eventually("old data found for the same account") { a2.screen() == "Main" && a2.groupNames() == listOf("Flat") }
        a2.close()
    }


    scenario("S11 admin phone is offline when somebody joins; sees the request when it comes back online") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        a.setOnline(false)
        b.login("uB", "Bob"); b.joinGroup(a.activeCode()!!, "Bob")
        eventually("B's request is in the cloud") { groupDocs() >= 8 }
        never("A (offline) cannot see it yet") { a.pendingRequests().isNotEmpty() }
        a.setOnline(true)
        eventually("A sees it as soon as it is online") { a.pendingRequests() == listOf("Bob") }
        a.close(); b.close()
    }

    scenario("S12 already-approved member types the code again on a new phone (no automatic list)") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        val code = a.activeCode()!!
        b.login("uB", "Bob"); b.joinGroup(code, "Bob")
        eventually("request") { a.pendingRequests() == listOf("Bob") }; a.approve("Bob"); eventually("in") { b.screen() == "Main" }
        synchronized(Cloud.lock) { Cloud.docs.keys.removeAll { it.startsWith("users/") } }
        val fresh = phone("pnew"); fresh.login("uB", "Bob"); fresh.joinGroup(code, "Bob")
        eventually("goes straight into the group, no second request") { fresh.screen() == "Main" }
        never("admin sees no new pending request") { a.pendingRequests().isNotEmpty() }
        a.close(); b.close(); fresh.close()
    }

    scenario("S13 wrong code (nobody created this group)") {
        val b = phone("pb"); b.login("uB", "Bob")
        val ok = b.joinGroup("0000-0000-0000-0000", "Bob")
        check("code is accepted syntactically", ok)
        eventually("B sees request-sent screen, not a crash") { b.screen() == "WaitingForGroup" || b.screen() == "PendingApproval" }
        eventually("app can tell the cloud has nothing for this code") { b.cloudInfo().contains("fromServer=true") }
        b.leave()
        eventually("B can remove it and is back at the start") { b.screen() == "Welcome" }
        b.close()
    }

    scenario("S14 group created while the admin's phone was offline is uploaded when it reconnects") {
        val a = phone("pa"); val b = phone("pb")
        a.login("uA", "Alice"); a.setOnline(false); a.createGroup("Flat", "Alice")
        check("nothing in the cloud yet", groupDocs() == 0)
        a.setOnline(true)
        eventually("uploaded after reconnect") { groupDocs() >= 7 }
        b.login("uB", "Bob"); b.joinGroup(a.activeCode()!!, "Bob")
        eventually("request reaches A") { a.pendingRequests() == listOf("Bob") }
        a.close(); b.close()
    }

    scenario("S15 three flatmates join together, admin approves all, everyone sees everyone") {
        val a = phone("pa"); val b = phone("pb"); val c = phone("pc"); val d = phone("pd")
        a.login("uA", "Alice"); a.createGroup("Flat", "Alice"); eventually("cloud") { groupDocs() >= 7 }
        val code = a.activeCode()!!
        b.login("uB", "Bob"); c.login("uC", "Cara"); d.login("uD", "Dan")
        b.joinGroup(code, "Bob"); c.joinGroup(code, "Cara"); d.joinGroup(code, "Dan")
        eventually("A sees 3 requests") { a.pendingRequests().toSet() == setOf("Bob", "Cara", "Dan") }
        a.approve("Bob"); a.approve("Cara"); a.approve("Dan")
        eventually("all three inside") { b.screen() == "Main" && c.screen() == "Main" && d.screen() == "Main" }
        eventually("B sees four active members") { b.members().count { it.contains(":APPROVED:on") } == 4 }
        a.close(); b.close(); c.close(); d.close()
    }

    println("\n==================== $passed checks passed, ${failures.size} failed")
    failures.forEach { println("  FAILED: $it") }
    if (Cloud.rejected.isNotEmpty()) println("(server rejected ${Cloud.rejected.size} writes in the last scenario)")
    System.exit(if (failures.isEmpty()) 0 else 1)
}
