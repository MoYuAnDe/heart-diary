package cn.heartdiary.m1.lab.sync

fun main() {
    check(apiOriginAllowed("https://diary.example.org", false))
    check(apiOriginAllowed("https://diary.home.example:8443", false))
    check(apiOriginAllowed("http://127.0.0.1:47831", true))
    check(!apiOriginAllowed("http://127.0.0.1:47831", false))
    for (value in listOf("", "http://diary.example.org", "https://user@diary.example.org", "https://diary.example.org/api", "https://diary.example.org?x=1", "https://diary.example.org#x", "https://diary.example.org:0", "https://diary.example.org:65536", "https://diary.example.org/", "https://diary.example.org:\\oops")) {
        check(!apiOriginAllowed(value, false)) { "Accepted invalid origin: $value" }
    }
    println("NAS endpoint policy: 14 checks passed")
}
