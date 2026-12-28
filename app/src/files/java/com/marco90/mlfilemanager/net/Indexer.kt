package com.marco90.mlfilemanager.net

import android.content.Context
import java.io.File

/** Il riconoscimento di cose e testo è solo in MlServer: qui non si analizza niente. */
object Indexer {
    const val AVAILABLE = false
    fun start(ctx: Context) {}
    fun stop() {}
    fun request(dir: File, keep: Boolean): Int = 0
    fun results(dir: File): Map<String, String> = emptyMap()
}
