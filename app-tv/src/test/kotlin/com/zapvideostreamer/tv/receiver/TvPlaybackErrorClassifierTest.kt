package com.zapvideostreamer.tv.receiver

import android.media.MediaDrmException
import androidx.media3.common.PlaybackException
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.UnknownHostException

class TvPlaybackErrorClassifierTest {
    @Test
    fun classifiesDrmErrorsByCodeOrCause() {
        assertThat(TvPlaybackErrorClassifier.classify(PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED, emptyList()))
            .isEqualTo(TvPlaybackErrorKind.DRM)
        assertThat(
            TvPlaybackErrorClassifier.classify(
                PlaybackException.ERROR_CODE_UNSPECIFIED,
                listOf(MediaDrmException("no drm")),
            ),
        )
            .isEqualTo(TvPlaybackErrorKind.DRM)
    }

    @Test
    fun classifiesNetworkErrorsByCodeOrCause() {
        assertThat(
            TvPlaybackErrorClassifier.classify(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                emptyList(),
            ),
        ).isEqualTo(TvPlaybackErrorKind.NETWORK)
        assertThat(
            TvPlaybackErrorClassifier.classify(
                PlaybackException.ERROR_CODE_UNSPECIFIED,
                listOf(UnknownHostException("offline")),
            ),
        ).isEqualTo(TvPlaybackErrorKind.NETWORK)
    }

    @Test
    fun fallsBackToGenericError() {
        assertThat(TvPlaybackErrorClassifier.classify(PlaybackException.ERROR_CODE_UNSPECIFIED, emptyList()))
            .isEqualTo(TvPlaybackErrorKind.GENERIC)
    }
}
