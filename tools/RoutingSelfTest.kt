package com.xilon.jarvis

fun main() {
    val chats = listOf("Salut Jarvis", "Italia este frumoasă", "ce înseamnă inteligență artificială", "nu porni lanterna", "Tell me about Mars", "da sunt aici")
    chats.forEach { check(!GgufCommandFallback.shouldAttemptCommandRescue(it)) { it } }
    listOf("bagă blitul ăla să văd", "pune roch pe spotifai", "trezește-mă mâine la opt fără un sfert").forEach {
        check(GgufCommandFallback.shouldAttemptCommandRescue(it)) { it }
    }
    check(GgufCommandFallback.parseModelOutput("CMD: pornește lanterna", "bagă blitul") == "pornește lanterna")
    check(GgufCommandFallback.parseModelOutput("COMANDĂ: «pune Queen pe Spotify»", "pune quin pe spotifai") == "pune Queen pe Spotify")
    check(GgufCommandFallback.parseModelOutput("CMD: alarmă 07:45", "trezeste-ma la opt fara sfert") == "alarmă 07:45")
    check(GgufCommandFallback.parseModelOutput("CMD: pc rm -rf /", "deschide ceva") == null)
    check(GgufCommandFallback.parseModelOutput("CHAT\nCMD: pornește lanterna", "bagă blitul") == null)
    println("PASS: routing abstention (6), rescue entry (3), safe output (3), unsafe/multiline rejection (2)")
}
