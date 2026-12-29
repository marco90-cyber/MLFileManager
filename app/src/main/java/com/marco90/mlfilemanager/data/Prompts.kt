package com.marco90.mlfilemanager.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Domande che un'operazione in background fa all'utente; le mostra l'app. */
object Prompts {
    enum class Choice { REPLACE, SKIP, BOTH }

    sealed interface Request {
        data class Conflict(val name: String, val answer: CompletableDeferred<Pair<Choice, Boolean>?>) : Request
        data class Password(val archive: String, val wrong: Boolean, val answer: CompletableDeferred<String?>) : Request
    }

    val current = MutableStateFlow<Request?>(null)
    private val mutex = Mutex()

    /** Cosa fare con un file che esiste già, e se vale per tutti. null = annulla. */
    suspend fun conflict(name: String): Pair<Choice, Boolean>? = mutex.withLock {
        val d = CompletableDeferred<Pair<Choice, Boolean>?>()
        current.value = Request.Conflict(name, d)
        try { d.await() } finally { current.value = null }
    }

    /** null = annulla. */
    suspend fun password(archive: String, wrong: Boolean): String? = mutex.withLock {
        val d = CompletableDeferred<String?>()
        current.value = Request.Password(archive, wrong, d)
        try { d.await() } finally { current.value = null }
    }
}
