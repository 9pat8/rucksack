package app.rucksack.ai

import android.content.Context

/** Direkte Verbindung zur nativen Bibliothek (llama.cpp). Nur von einem Thread aus benutzen (ausser abort). */
object LlamaNative {
    @Volatile
    private var ready = false

    @Synchronized
    fun ensureReady(ctx: Context) {
        if (ready) return
        System.loadLibrary("rucksack_ai")
        init(ctx.applicationInfo.nativeLibraryDir)
        ready = true
    }

    external fun init(nativeLibDir: String)
    external fun load(path: ByteArray, nCtx: Int, nThreads: Int): Int
    external fun unload()
    external fun startTurn(roles: Array<ByteArray>, contents: Array<ByteArray>, maxTokens: Int): Int
    external fun loadVision(path: ByteArray, nThreads: Int): Int
    external fun hasVision(): Boolean
    external fun startTurnImage(roles: Array<ByteArray>, contents: Array<ByteArray>, image: ByteArray, imageMsg: Int, maxTokens: Int): Int
    external fun nextPiece(): ByteArray?
    external fun abort()
    external fun info(): String
    external fun promptTokens(): Int
    external fun reusedTokens(): Int
    external fun contextSize(): Int

    const val OK = 0
    const val NOT_LOADED = 1
    const val DECODE_ERROR = 2
    const val TOO_LONG = 3
    const val ABORTED = 4
}
