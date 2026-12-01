package com.kaddie.app.data.price

import com.kaddie.app.data.remote.ErrorDto
import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.data.remote.RemoteResult
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import retrofit2.Response
import java.io.IOException

/** Exécute un appel Retrofit vers l'API Komparo et traduit les échecs (réseau, HTTP, JSON illisible) en [RemoteError]. */
internal suspend fun <D, T> komparoCall(json: Json, block: suspend () -> Response<D>, map: (D?) -> T): RemoteResult<T> {
    val response = try {
        block()
    } catch (e: IOException) {
        return RemoteResult.Failure(RemoteError.Network(e))
    } catch (e: SerializationException) {
        // Retrofit décode le corps pendant l'appel : une réponse illisible arrive ici.
        return RemoteResult.Failure(RemoteError.Invalid("Réponse illisible"))
    }
    if (!response.isSuccessful) return RemoteResult.Failure(komparoError(json, response))
    return try {
        RemoteResult.Success(map(response.body()))
    } catch (e: SerializationException) {
        RemoteResult.Failure(RemoteError.Invalid("Réponse illisible"))
    } catch (e: IllegalArgumentException) {
        RemoteResult.Failure(RemoteError.Invalid("Réponse vide"))
    }
}

private fun komparoError(json: Json, response: Response<*>): RemoteError {
    val status = response.code()
    val body = runCatching { response.errorBody()?.string() }.getOrNull()
    val message = body?.let { runCatching { json.decodeFromString<ErrorDto>(it).message }.getOrNull() } ?: "Erreur $status"
    return when {
        status == 401 || status == 403 -> RemoteError.Unauthorized
        status == 404 -> RemoteError.NotFound
        status == 408 || status == 429 || status >= 500 -> RemoteError.Server(status)
        status == 413 -> RemoteError.Invalid("Document trop volumineux")
        else -> RemoteError.Invalid(message)
    }
}
