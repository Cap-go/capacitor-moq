/*
 * Vendored from software-mansion-labs/moq-kit (Apache-2.0), commit 4f4a706.
 * See android/NOTICE.
 */
package app.capgo.moq.moqkit

/**
 * Thrown when the selected media codec cannot be encoded or decoded on this device.
 *
 * Use [app.capgo.moq.moqkit.publish.encoder.VideoEncoderConfig.isSupported],
 * [app.capgo.moq.moqkit.publish.encoder.AudioEncoderConfig.isSupported],
 * [app.capgo.moq.moqkit.subscribe.VideoTrackInfo.isPlayable], or
 * [app.capgo.moq.moqkit.subscribe.AudioTrackInfo.isPlayable] to check support before
 * starting publish or playback work.
 */
class UnsupportedCodecException(message: String) : IllegalArgumentException(message)
