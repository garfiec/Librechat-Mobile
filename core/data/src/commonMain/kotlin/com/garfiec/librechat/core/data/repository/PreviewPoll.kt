package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.response.FilePreviewResponse
import kotlinx.coroutines.delay

private const val POLL_INTERVAL_MS = 2_500L
private const val POLL_MAX_ATTEMPTS = 30
private const val POLL_MAX_CONSECUTIVE_ERRORS = 5
private const val HTTP_NOT_FOUND = 404

/**
 * Asks [fetch] for a file's preview until it is terminal, until [POLL_MAX_CONSECUTIVE_ERRORS]
 * requests in a row fail, or until [POLL_MAX_ATTEMPTS] requests are spent. The interval and the error
 * cap are upstream's (`previewRefetchInterval`); the budget (~75 s) is ours and brackets the server's
 * 60 s extraction timeout, after which its lazy sweep reports a stuck record as `failed`.
 *
 * One failed request does not end the loop: the poll runs after the stream has closed, often
 * while the app is changing networks. A 404 does: the file or the route is not there. A run of
 * failures returns the last [Result.Error]; a budget spent while still pending returns that
 * `pending` record. The caller decides how to show both.
 */
internal suspend fun pollPreview(fetch: suspend () -> FilePreviewResponse): Result<FilePreviewResponse> {
    var consecutiveErrors = 0
    var last: Result<FilePreviewResponse> = Result.Error(IllegalStateException("No preview poll ran"))
    repeat(POLL_MAX_ATTEMPTS) { attempt ->
        if (attempt > 0) delay(POLL_INTERVAL_MS)
        val result = safeApiCall { fetch() }
        last = result
        when (result) {
            is Result.Success -> {
                if (result.data.isTerminal) return result
                consecutiveErrors = 0
            }
            is Result.Error -> {
                val gone = (result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND
                if (gone || ++consecutiveErrors >= POLL_MAX_CONSECUTIVE_ERRORS) return result
            }
            is Result.Loading -> { /* safeApiCall never emits Loading */ }
        }
    }
    return last
}
