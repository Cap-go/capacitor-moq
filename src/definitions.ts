import type { PermissionState, PluginListenerHandle } from '@capacitor/core';

/**
 * Which way a camera faces.
 */
export type CameraPosition = 'front' | 'back' | 'external' | 'unknown';

/**
 * Physical lens family of a camera.
 *
 * - `wide`: the main camera (about 24-28 mm equivalent).
 * - `ultraWide`: wide-angle lens (about 13-16 mm equivalent).
 * - `telephoto`: zoom lens (about 50 mm equivalent or more).
 * - `multi`: a logical camera that switches between several lenses as you zoom
 *   (iOS dual/triple camera, Android logical multi-camera). Use `setZoom()` to reach the
 *   ultra-wide (`zoom < 1`) or telephoto lens.
 * - `unknown`: the platform does not report enough data to classify the lens.
 */
export type CameraLens = 'wide' | 'ultraWide' | 'telephoto' | 'multi' | 'unknown';

/**
 * A camera that can be used for a broadcast.
 */
export interface CameraDevice {
  /**
   * Stable identifier to pass to `setCamera()` or `startBroadcast({ cameraId })`.
   *
   * iOS: `AVCaptureDevice.uniqueID`. Android: Camera2 camera id.
   */
  deviceId: string;
  /** Human readable name, for example `Back Ultra Wide Camera`. */
  label: string;
  /** Which way the camera faces. */
  position: CameraPosition;
  /** Lens family. */
  lens: CameraLens;
  /** 35 mm equivalent focal length in millimetres, when the platform reports it. */
  focalLength35mm?: number;
  /** Smallest zoom factor accepted by `setZoom()` for this camera. */
  minZoom: number;
  /** Largest zoom factor accepted by `setZoom()` for this camera. */
  maxZoom: number;
  /** Whether the camera has a torch (flash light). */
  hasTorch: boolean;
}

/**
 * Result of `listCameras()`.
 */
export interface ListCamerasResult {
  /** Cameras available on this device. */
  cameras: CameraDevice[];
}

/**
 * Options for `setCamera()`.
 */
export interface SetCameraOptions {
  /** `deviceId` from `listCameras()`. */
  deviceId: string;
}

/**
 * Options for `setZoom()`.
 */
export interface SetZoomOptions {
  /**
   * Zoom factor. `1` is the default field of view of the selected camera.
   *
   * On `multi` cameras, values below `1` switch to the ultra-wide lens and larger values
   * switch to the telephoto lens when the device has one. Values are clamped to
   * `[minZoom, maxZoom]` of the selected camera.
   */
  zoom: number;
}

/**
 * Options for `setTorch()`.
 */
export interface SetTorchOptions {
  /** Turn the torch on or off. */
  enabled: boolean;
}

/**
 * Video codec used for publishing.
 */
export type VideoCodec = 'h264' | 'h265';

/**
 * Audio codec used for publishing.
 */
export type AudioCodec = 'opus' | 'aac';

/**
 * Orientation of the encoded video.
 */
export type VideoOrientation = 'portrait' | 'portraitUpsideDown' | 'landscapeLeft' | 'landscapeRight';

/**
 * Video encoder settings.
 */
export interface VideoConfig {
  /**
   * Encoded width in pixels.
   *
   * @default 1280
   */
  width?: number;
  /**
   * Encoded height in pixels.
   *
   * @default 720
   */
  height?: number;
  /**
   * Target bitrate in bits per second.
   *
   * @default 2500000
   */
  bitrate?: number;
  /**
   * Target frame rate.
   *
   * @default 30
   */
  frameRate?: number;
  /**
   * Seconds between keyframes. Lower values let new viewers join faster.
   *
   * @default 2
   */
  keyframeInterval?: number;
  /**
   * Video codec. `h264` is the safest choice for browser playback with `@moq/watch`.
   *
   * @default 'h264'
   */
  codec?: VideoCodec;
  /**
   * Orientation of the encoded frames. Defaults to `landscapeRight` when `width >= height`,
   * otherwise `portrait`.
   */
  orientation?: VideoOrientation;
}

/**
 * Audio encoder settings.
 */
export interface AudioConfig {
  /**
   * Audio codec.
   *
   * @default 'opus'
   */
  codec?: AudioCodec;
  /**
   * Target bitrate in bits per second.
   *
   * @default 128000
   */
  bitrate?: number;
  /**
   * Sample rate in Hz.
   *
   * @default 48000
   */
  sampleRate?: number;
  /**
   * Number of channels (1 = mono, 2 = stereo).
   *
   * @default 1
   */
  channels?: number;
}

/**
 * Android foreground service notification shown while a broadcast is live.
 */
export interface BroadcastNotification {
  /**
   * Notification title.
   *
   * @default 'Live broadcast'
   */
  title?: string;
  /**
   * Notification text.
   *
   * @default 'Streaming camera and microphone'
   */
  text?: string;
}

/**
 * Options for `startBroadcast()`.
 */
export interface StartBroadcastOptions {
  /**
   * MoQ relay URL, including any auth token query parameter your relay needs.
   *
   * Examples: `https://relay.example.com/anon`, `https://cdn.moq.dev/anon`, or your
   * Cloudflare MoQ relay endpoint.
   */
  relayUrl: string;
  /**
   * Broadcast path on the relay. Use a different path per phone, for example
   * `match-42/cam-north` and `match-42/cam-south`, so several devices can publish to the
   * same match at the same time.
   */
  path: string;
  /**
   * Camera to start with. Defaults to the camera selected with `setCamera()`, or the back
   * wide camera.
   */
  cameraId?: string;
  /**
   * Video settings, or `false` to publish audio only.
   */
  video?: VideoConfig | false;
  /**
   * Audio settings, or `false` to publish video only.
   */
  audio?: AudioConfig | false;
  /**
   * Start with the microphone muted (silence is sent, the audio track stays live).
   *
   * @default false
   */
  muted?: boolean;
  /**
   * Reconnect automatically when the relay connection drops. Capture keeps running while
   * reconnecting.
   *
   * @default true
   */
  reconnect?: boolean;
  /**
   * Keep the screen awake while live (iOS idle timer, Android `FLAG_KEEP_SCREEN_ON`).
   *
   * @default true
   */
  keepAwake?: boolean;
  /**
   * Android only: foreground service notification shown while live.
   */
  notification?: BroadcastNotification;
}

/**
 * Broadcast lifecycle state.
 *
 * - `idle`: nothing is running.
 * - `connecting`: opening the QUIC connection to the relay.
 * - `live`: connected and publishing.
 * - `reconnecting`: the connection dropped and the plugin is retrying.
 * - `error`: the broadcast stopped because of an error (see `error`).
 */
export type BroadcastState = 'idle' | 'connecting' | 'live' | 'reconnecting' | 'error';

/**
 * Current broadcast status, also sent with the `statusChange` event.
 */
export interface BroadcastStatus {
  /** Lifecycle state. */
  state: BroadcastState;
  /** Relay URL of the current broadcast. */
  relayUrl?: string;
  /** Broadcast path of the current broadcast. */
  path?: string;
  /** `deviceId` of the camera in use. */
  cameraId?: string;
  /** Whether the microphone is muted. */
  muted: boolean;
  /** Error message when `state` is `error`, or the last reconnect reason. */
  error?: string;
}

/**
 * Per-track publish state.
 */
export type TrackState = 'idle' | 'disabled' | 'starting' | 'active' | 'failed' | 'stopped' | 'none';

/**
 * Live statistics returned by `getStats()`.
 */
export interface BroadcastStats {
  /** Lifecycle state. */
  state: BroadcastState;
  /** Milliseconds since the broadcast went live, or 0. */
  durationMs: number;
  /** Video track state, `none` when video is disabled. */
  video: TrackState;
  /** Audio track state, `none` when audio is disabled. */
  audio: TrackState;
  /** Number of reconnects since `startBroadcast()`. */
  reconnects: number;
  /** QUIC round trip time in milliseconds. */
  rttMs?: number;
  /** Estimated send rate in bits per second. */
  sendBitrate?: number;
  /** Total bytes sent on the current connection. */
  bytesSent?: number;
  /** Total bytes lost on the current connection. */
  bytesLost?: number;
  /** Packets sent on the current connection. */
  packetsSent?: number;
  /** Packets lost on the current connection. */
  packetsLost?: number;
}

/**
 * Options for `setMuted()`.
 */
export interface SetMutedOptions {
  /** `true` sends silence, `false` sends the microphone. */
  muted: boolean;
}

/**
 * Native camera preview position, in CSS pixels relative to the WebView.
 */
export interface ShowPreviewOptions {
  /** Left offset. */
  x: number;
  /** Top offset. */
  y: number;
  /** Preview width. */
  width: number;
  /** Preview height. */
  height: number;
  /**
   * Corner radius in CSS pixels.
   *
   * @default 0
   */
  cornerRadius?: number;
}

/**
 * Camera and microphone permission status.
 */
export interface PermissionStatus {
  /** Camera permission. */
  camera: PermissionState;
  /** Microphone permission. */
  microphone: PermissionState;
}

/**
 * Permissions that can be requested.
 */
export type MoqPermissionType = 'camera' | 'microphone';

/**
 * Options for `requestPermissions()`.
 */
export interface MoqPermissionRequest {
  /** Permissions to request. Defaults to both. */
  permissions?: MoqPermissionType[];
}

/**
 * Error event payload.
 */
export interface BroadcastErrorEvent {
  /** Human readable message. */
  message: string;
  /** Whether the plugin will retry on its own. */
  recoverable: boolean;
}

/**
 * Plugin version payload.
 */
export interface PluginVersionResult {
  /** Version identifier returned by the platform implementation. */
  version: string;
}

/**
 * Native Media over QUIC (MoQ) broadcaster: camera and microphone capture, hardware
 * encoding and MoQ publishing from iOS and Android.
 *
 * Playback is not part of this plugin: watch the broadcast in the WebView with
 * `@moq/watch` (or any MoQ player) using the same relay URL and path.
 */
export interface MoqBroadcasterPlugin {
  /**
   * List the cameras of this device, including ultra-wide and telephoto lenses when the
   * platform exposes them.
   */
  listCameras(): Promise<ListCamerasResult>;

  /**
   * Select the camera to use. Switches live when a broadcast is running (viewers keep
   * watching without reconnecting), otherwise selects the camera for the next
   * `startBroadcast()`.
   */
  setCamera(options: SetCameraOptions): Promise<void>;

  /**
   * Set the zoom factor of the selected camera. On `multi` cameras this also moves
   * between the ultra-wide, wide and telephoto lenses.
   */
  setZoom(options: SetZoomOptions): Promise<void>;

  /**
   * Turn the torch of the selected camera on or off.
   */
  setTorch(options: SetTorchOptions): Promise<void>;

  /**
   * Connect to the relay and publish camera and microphone at `path`.
   *
   * Resolves when the relay connection is open and the broadcast is announced.
   * Only one broadcast runs per app at a time; run one phone per path for multi-camera
   * matches.
   */
  startBroadcast(options: StartBroadcastOptions): Promise<BroadcastStatus>;

  /**
   * Stop the broadcast, release the camera and microphone and close the relay connection.
   */
  stopBroadcast(): Promise<void>;

  /**
   * Mute or unmute the microphone without stopping the audio track.
   */
  setMuted(options: SetMutedOptions): Promise<void>;

  /**
   * Current broadcast status.
   */
  getStatus(): Promise<BroadcastStatus>;

  /**
   * Live connection and track statistics.
   */
  getStats(): Promise<BroadcastStats>;

  /**
   * Show a native camera preview above the WebView at the given rectangle. The preview
   * works before and during a broadcast.
   */
  showPreview(options: ShowPreviewOptions): Promise<void>;

  /**
   * Remove the native camera preview.
   */
  hidePreview(): Promise<void>;

  /**
   * Check camera and microphone permissions.
   */
  checkPermissions(): Promise<PermissionStatus>;

  /**
   * Request camera and microphone permissions.
   */
  requestPermissions(options?: MoqPermissionRequest): Promise<PermissionStatus>;

  /**
   * Listen for broadcast state changes.
   */
  addListener(
    eventName: 'statusChange',
    listenerFunc: (status: BroadcastStatus) => void,
  ): Promise<PluginListenerHandle>;

  /**
   * Listen for broadcast errors, including recoverable relay disconnects.
   */
  addListener(eventName: 'error', listenerFunc: (event: BroadcastErrorEvent) => void): Promise<PluginListenerHandle>;

  /**
   * Remove all listeners for this plugin.
   */
  removeAllListeners(): Promise<void>;

  /**
   * Returns the platform implementation version marker.
   */
  getPluginVersion(): Promise<PluginVersionResult>;
}
