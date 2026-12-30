package com.nuvio.tv.livetv.multiview

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource

/**
 * Turns a pane's [PlaybackException] into a short, shared-device-aware message — never the raw
 * provider URL, credentials, or license key a [Throwable.message] can carry — and says whether
 * it's worth a retry.
 *
 * Ported from NuvioSportsPlus's `MultiviewPlaybackSession.kt` (it lived nested in that file there;
 * split out here since none of its logic depends on the rest of that session class). No
 * dependencies beyond Media3 — nothing in this file needed adapting.
 */
internal object MultiviewPlaybackErrors {
    /**
     * Worth reconnecting: dropped connections, timeouts, provider hiccups and connection limits
     * (another stream may free up). Not refused/missing streams, protected channels or decoders.
     */
    fun isRetryable(error: PlaybackException): Boolean {
        var cause: Throwable? = error
        repeat(12) {
            val current = cause ?: return@repeat
            if (current is HttpDataSource.InvalidResponseCodeException) {
                return when (current.responseCode) {
                    401, 403, 404, 410 -> false
                    else -> true
                }
            }
            cause = current.cause
        }
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            // The TV took this pane's decoder away for a moment (another pane or app needed it).
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED -> true
            else -> false
        }
    }

    fun describe(error: PlaybackException): String {
        var cause: Throwable? = error
        repeat(12) {
            val current = cause ?: return@repeat
            if (current is HttpDataSource.InvalidResponseCodeException) {
                return when (current.responseCode) {
                    401, 403 -> "The provider refused this stream. Check the account or try another channel."
                    429, 456, 458, 509 -> "The provider's connection limit was reached. Remove a pane or try again."
                    404 -> "This stream is unavailable. Try another channel."
                    in 500..599 -> "The provider is having trouble. Try again later."
                    else -> "The provider couldn't open this stream. Try again."
                }
            }
            cause = current.cause
        }
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ->
                "This TV can't decode this stream alongside the others. Remove a pane or choose another channel."
            PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR,
            PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
            PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
            PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR,
            PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION,
            PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED,
            PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED ->
                "This protected channel couldn't be unlocked. Try another channel."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "Can't reach this stream. Check the connection or try again."
            else -> "This stream couldn't play. Retry or choose another channel."
        }
    }
}
