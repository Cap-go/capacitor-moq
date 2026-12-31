# @capgo/capacitor-moq

<a href="https://capgo.app/?ref=plugin_moq"><img src="https://capgo.app/readme-banner.svg?repo=Cap-go/capacitor-moq" alt="Capgo - Build Capacitor apps with AI, ship updates instantly" /></a>

<div align="center">
  <p><b>Capgo</b>: push fixes to your Capacitor users in minutes, build signed iOS and Android apps without a Mac, and roll back in one click.</p>
  <h2><a href="https://capgo.app/register/?ref=plugin_moq">➡️ Get started for free</a></h2>
  <p>14-day free trial</p>
</div>

> 🤖 **Building with an AI coding agent?** Install [Capgo skills](https://capgo.app/skills/?ref=plugin_moq) so Claude Code, Codex, Cursor, Copilot, or Gemini CLI know how to install and use `@capgo/capacitor-moq` in your Capacitor app: `npx skills add Cap-go/capgo-skills`. Then ask your agent: *"Add @capgo/capacitor-moq to my Capacitor app and wire it up."* [Agent setup guides](https://capgo.app/agents/?ref=plugin_moq) · [Hosted MCP](https://capgo.app/docs/ai/mcp/?ref=plugin_moq)

Native **Media over QUIC (MoQ)** broadcaster for Capacitor: camera and microphone capture, hardware encoding and MoQ publishing from iPhone and Android, with lens selection (front, back, wide, ultra-wide, telephoto), zoom, torch, live camera switching, auto-reconnect and background-safe publishing.

Watch the broadcast in your WebView (or any browser) with [`@moq/watch`](https://www.npmjs.com/package/@moq/watch) from [moq-dev/moq](https://github.com/moq-dev/moq) using the same relay URL and path.

## Built and maintained with AI

We build, improve and fix our plugins with heavy use of AI, so issues usually get fixed in under a day and pull requests get feedback the same day. A human still reviews, tests and merges 50+ pull requests daily.

- Most plugin issues get a fix pull request the same day, often within a couple of hours, and are usually resolved in one to two days.
- Every pull request goes through our AI review system, usually within minutes.
- Our AI pre-checks tests, code review, conventions and security, then a human reviews, tests and merges.
- A human, Martin, reviews, tests and merges 50+ pull requests every day.
- In the last 90 days, 95% of plugin issues were resolved.

[Learn more about how we build with AI](https://capgo.app/docs/plugins/ai-engineering/)

## Why this plugin exists

Live broadcasting from a WebView (WebCodecs / WebTransport) hits thermal and backgrounding limits fast on real phones. This plugin keeps the UI and playback in the WebView and moves capture, encoding and publishing to native code built on [moq-kit](https://github.com/software-mansion-labs/moq-kit) by Software Mansion and the [moq-dev/moq](https://github.com/moq-dev/moq) 0.22 Rust stack (`moq-swift` 0.22 on iOS, `dev.moq:moq` 0.22 on Android).

### What it does

- Publishes H.264/H.265 video and Opus/AAC audio to any MoQ relay (moq-relay, `cdn.moq.dev`, Cloudflare MoQ relay, self-hosted).
- Lists every camera with its lens family and zoom range, and switches camera live without dropping viewers.
- Lets several phones publish distinct paths to the same match at the same time (one path per device).
- Keeps broadcasting with the screen off or the app in the background on Android (camera + microphone foreground service, wake lock, Wi-Fi lock).
- Owns the iOS `AVAudioSession` (category, interruptions, media server resets) so you do not have to.
- Reconnects automatically when the relay connection drops, while capture keeps running.
- Shows an optional native camera preview above the WebView.

### What it does not do

- Playback: use `@moq/watch` in the WebView.
- Screen sharing and multi-camera on one phone (moq-kit supports them, they are not exposed yet).

## Compatibility

| Plugin version | Capacitor compatibility | Maintained |
| -------------- | ----------------------- | ---------- |
| v9.\*.\*       | v9.\*.\*                | ✅          |

- iOS 16+, **Swift Package Manager only** (MoQKit and the Rust bindings ship as Swift packages; a CocoaPods install builds but every call rejects).
- Android API 29+ at runtime (the plugin declares minSdk 26 so it installs in any Capacitor 9 app).
- Web: not supported (use `@moq/publish` in the browser).

## Install

```bash
npm install @capgo/capacitor-moq
npx cap sync
```

You can also use our AI-Assisted Setup: `npx skills add https://github.com/cap-go/capacitor-skills --skill capacitor-plugins`, then ask your agent to install `@capgo/capacitor-moq`.

### iOS

Add to `ios/App/App/Info.plist`:

```xml
<key>NSCameraUsageDescription</key>
<string>The camera is used to broadcast live video.</string>
<key>NSMicrophoneUsageDescription</key>
<string>The microphone is used to broadcast live audio.</string>
<!-- Optional: keep audio publishing while the app is in the background -->
<key>UIBackgroundModes</key>
<array>
  <string>audio</string>
</array>
```

iOS pauses the camera when the app leaves the foreground (Apple restriction, except on devices that support multitasking camera access). Audio keeps publishing with the `audio` background mode. The plugin keeps the screen awake while live by default (`keepAwake`).

### Android

Nothing to add: the plugin manifest declares `INTERNET`, `CAMERA`, `RECORD_AUDIO`, `FOREGROUND_SERVICE_CAMERA`, `FOREGROUND_SERVICE_MICROPHONE`, `WAKE_LOCK` and the foreground service. The Gradle file registers `https://maven.moq.dev` (where `dev.moq` is published) for the app automatically. If your app uses `dependencyResolutionManagement` with `RepositoriesMode.FAIL_ON_PROJECT_REPOS`, add it yourself:

```groovy
maven { url 'https://maven.moq.dev'; content { includeGroup 'dev.moq' } }
```

On Android 13+ request `POST_NOTIFICATIONS` if you want the live notification to be visible.

## Usage

```typescript
import { MoqBroadcaster } from '@capgo/capacitor-moq';

await MoqBroadcaster.requestPermissions();

// Pick the lens for the venue
const { cameras } = await MoqBroadcaster.listCameras();
const ultraWide = cameras.find((c) => c.position === 'back' && c.lens === 'ultraWide');

MoqBroadcaster.addListener('statusChange', (s) => console.log('state', s.state, s.error));
MoqBroadcaster.addListener('error', (e) => console.warn(e.message, e.recoverable));

await MoqBroadcaster.startBroadcast({
  relayUrl: 'https://cdn.moq.dev/anon', // or your Cloudflare / self-hosted relay
  path: 'match-42/cam-north', // one path per phone
  cameraId: ultraWide?.deviceId,
  video: { width: 1280, height: 720, bitrate: 2_500_000, frameRate: 30 },
  audio: { codec: 'opus' },
});

await MoqBroadcaster.setZoom({ zoom: 2 }); // on multi-lens cameras, <1 = ultra-wide, >1 = telephoto
await MoqBroadcaster.setMuted({ muted: true });
console.log(await MoqBroadcaster.getStats()); // rtt, send bitrate, track states, reconnects

await MoqBroadcaster.stopBroadcast();
```

Watch it in the WebView:

```html
<script type="module">
  import '@moq/watch/element';
</script>
<moq-watch url="https://cdn.moq.dev/anon" name="match-42/cam-north"><canvas></canvas></moq-watch>
```

### Multi-camera matches

Run the app on several phones and give each one its own `path` under the same prefix (`match-42/cam-north`, `match-42/cam-south`, ...). Each phone opens its own QUIC connection and publishes independently; spectators pick a path (or discover them by prefix) in `@moq/watch`.

## Example App

`example-app/` is a Capacitor app that lists cameras, shows the native preview, goes live, mutes and prints stats.

## Credits

Built on [moq-kit](https://github.com/software-mansion-labs/moq-kit) (Apache-2.0, Software Mansion) and [moq-dev/moq](https://github.com/moq-dev/moq) (MIT/Apache-2.0, Luke Curley and contributors). The Android publish layer of moq-kit is vendored (see `android/NOTICE`) because the published Maven artifact still uses the pre-0.22 bindings.

## API

<docgen-index>

* [`listCameras()`](#listcameras)
* [`setCamera(...)`](#setcamera)
* [`setZoom(...)`](#setzoom)
* [`setTorch(...)`](#settorch)
* [`startBroadcast(...)`](#startbroadcast)
* [`stopBroadcast()`](#stopbroadcast)
* [`setMuted(...)`](#setmuted)
* [`getStatus()`](#getstatus)
* [`getStats()`](#getstats)
* [`showPreview(...)`](#showpreview)
* [`hidePreview()`](#hidepreview)
* [`checkPermissions()`](#checkpermissions)
* [`requestPermissions(...)`](#requestpermissions)
* [`addListener('statusChange', ...)`](#addlistenerstatuschange-)
* [`addListener('error', ...)`](#addlistenererror-)
* [`removeAllListeners()`](#removealllisteners)
* [`getPluginVersion()`](#getpluginversion)
* [Interfaces](#interfaces)
* [Type Aliases](#type-aliases)

</docgen-index>

<docgen-api>
<!--Update the source file JSDoc comments and rerun docgen to update the docs below-->

Native Media over QUIC (MoQ) broadcaster: camera and microphone capture, hardware
encoding and MoQ publishing from iOS and Android.

Playback is not part of this plugin: watch the broadcast in the WebView with
`@moq/watch` (or any MoQ player) using the same relay URL and path.

### listCameras()

```typescript
listCameras() => Promise<ListCamerasResult>
```

List the cameras of this device, including ultra-wide and telephoto lenses when the
platform exposes them.

**Returns:** <code>Promise&lt;<a href="#listcamerasresult">ListCamerasResult</a>&gt;</code>

--------------------


### setCamera(...)

```typescript
setCamera(options: SetCameraOptions) => Promise<void>
```

Select the camera to use. Switches live when a broadcast is running (viewers keep
watching without reconnecting), otherwise selects the camera for the next
`startBroadcast()`.

| Param         | Type                                                          |
| ------------- | ------------------------------------------------------------- |
| **`options`** | <code><a href="#setcameraoptions">SetCameraOptions</a></code> |

--------------------


### setZoom(...)

```typescript
setZoom(options: SetZoomOptions) => Promise<void>
```

Set the zoom factor of the selected camera. On `multi` cameras this also moves
between the ultra-wide, wide and telephoto lenses.

| Param         | Type                                                      |
| ------------- | --------------------------------------------------------- |
| **`options`** | <code><a href="#setzoomoptions">SetZoomOptions</a></code> |

--------------------


### setTorch(...)

```typescript
setTorch(options: SetTorchOptions) => Promise<void>
```

Turn the torch of the selected camera on or off.

| Param         | Type                                                        |
| ------------- | ----------------------------------------------------------- |
| **`options`** | <code><a href="#settorchoptions">SetTorchOptions</a></code> |

--------------------


### startBroadcast(...)

```typescript
startBroadcast(options: StartBroadcastOptions) => Promise<BroadcastStatus>
```

Connect to the relay and publish camera and microphone at `path`.

Resolves when the relay connection is open and the broadcast is announced.
Only one broadcast runs per app at a time; run one phone per path for multi-camera
matches.

| Param         | Type                                                                    |
| ------------- | ----------------------------------------------------------------------- |
| **`options`** | <code><a href="#startbroadcastoptions">StartBroadcastOptions</a></code> |

**Returns:** <code>Promise&lt;<a href="#broadcaststatus">BroadcastStatus</a>&gt;</code>

--------------------


### stopBroadcast()

```typescript
stopBroadcast() => Promise<void>
```

Stop the broadcast, release the camera and microphone and close the relay connection.

--------------------


### setMuted(...)

```typescript
setMuted(options: SetMutedOptions) => Promise<void>
```

Mute or unmute the microphone without stopping the audio track.

| Param         | Type                                                        |
| ------------- | ----------------------------------------------------------- |
| **`options`** | <code><a href="#setmutedoptions">SetMutedOptions</a></code> |

--------------------


### getStatus()

```typescript
getStatus() => Promise<BroadcastStatus>
```

Current broadcast status.

**Returns:** <code>Promise&lt;<a href="#broadcaststatus">BroadcastStatus</a>&gt;</code>

--------------------


### getStats()

```typescript
getStats() => Promise<BroadcastStats>
```

Live connection and track statistics.

**Returns:** <code>Promise&lt;<a href="#broadcaststats">BroadcastStats</a>&gt;</code>

--------------------


### showPreview(...)

```typescript
showPreview(options: ShowPreviewOptions) => Promise<void>
```

Show a native camera preview above the WebView at the given rectangle. The preview
works before and during a broadcast.

| Param         | Type                                                              |
| ------------- | ----------------------------------------------------------------- |
| **`options`** | <code><a href="#showpreviewoptions">ShowPreviewOptions</a></code> |

--------------------


### hidePreview()

```typescript
hidePreview() => Promise<void>
```

Remove the native camera preview.

--------------------


### checkPermissions()

```typescript
checkPermissions() => Promise<PermissionStatus>
```

Check camera and microphone permissions.

**Returns:** <code>Promise&lt;<a href="#permissionstatus">PermissionStatus</a>&gt;</code>

--------------------


### requestPermissions(...)

```typescript
requestPermissions(options?: MoqPermissionRequest | undefined) => Promise<PermissionStatus>
```

Request camera and microphone permissions.

| Param         | Type                                                                  |
| ------------- | --------------------------------------------------------------------- |
| **`options`** | <code><a href="#moqpermissionrequest">MoqPermissionRequest</a></code> |

**Returns:** <code>Promise&lt;<a href="#permissionstatus">PermissionStatus</a>&gt;</code>

--------------------


### addListener('statusChange', ...)

```typescript
addListener(eventName: 'statusChange', listenerFunc: (status: BroadcastStatus) => void) => Promise<PluginListenerHandle>
```

Listen for broadcast state changes.

| Param              | Type                                                                             |
| ------------------ | -------------------------------------------------------------------------------- |
| **`eventName`**    | <code>'statusChange'</code>                                                      |
| **`listenerFunc`** | <code>(status: <a href="#broadcaststatus">BroadcastStatus</a>) =&gt; void</code> |

**Returns:** <code>Promise&lt;<a href="#pluginlistenerhandle">PluginListenerHandle</a>&gt;</code>

--------------------


### addListener('error', ...)

```typescript
addListener(eventName: 'error', listenerFunc: (event: BroadcastErrorEvent) => void) => Promise<PluginListenerHandle>
```

Listen for broadcast errors, including recoverable relay disconnects.

| Param              | Type                                                                                    |
| ------------------ | --------------------------------------------------------------------------------------- |
| **`eventName`**    | <code>'error'</code>                                                                    |
| **`listenerFunc`** | <code>(event: <a href="#broadcasterrorevent">BroadcastErrorEvent</a>) =&gt; void</code> |

**Returns:** <code>Promise&lt;<a href="#pluginlistenerhandle">PluginListenerHandle</a>&gt;</code>

--------------------


### removeAllListeners()

```typescript
removeAllListeners() => Promise<void>
```

Remove all listeners for this plugin.

--------------------


### getPluginVersion()

```typescript
getPluginVersion() => Promise<PluginVersionResult>
```

Returns the platform implementation version marker.

**Returns:** <code>Promise&lt;<a href="#pluginversionresult">PluginVersionResult</a>&gt;</code>

--------------------


### Interfaces


#### ListCamerasResult

Result of `listCameras()`.

| Prop          | Type                        | Description                       |
| ------------- | --------------------------- | --------------------------------- |
| **`cameras`** | <code>CameraDevice[]</code> | Cameras available on this device. |


#### CameraDevice

A camera that can be used for a broadcast.

| Prop                  | Type                                                      | Description                                                                                                                                |
| --------------------- | --------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| **`deviceId`**        | <code>string</code>                                       | Stable identifier to pass to `setCamera()` or `startBroadcast({ cameraId })`. iOS: `AVCaptureDevice.uniqueID`. Android: Camera2 camera id. |
| **`label`**           | <code>string</code>                                       | Human readable name, for example `Back Ultra Wide Camera`.                                                                                 |
| **`position`**        | <code><a href="#cameraposition">CameraPosition</a></code> | Which way the camera faces.                                                                                                                |
| **`lens`**            | <code><a href="#cameralens">CameraLens</a></code>         | Lens family.                                                                                                                               |
| **`focalLength35mm`** | <code>number</code>                                       | 35 mm equivalent focal length in millimetres, when the platform reports it.                                                                |
| **`minZoom`**         | <code>number</code>                                       | Smallest zoom factor accepted by `setZoom()` for this camera.                                                                              |
| **`maxZoom`**         | <code>number</code>                                       | Largest zoom factor accepted by `setZoom()` for this camera.                                                                               |
| **`hasTorch`**        | <code>boolean</code>                                      | Whether the camera has a torch (flash light).                                                                                              |


#### SetCameraOptions

Options for `setCamera()`.

| Prop           | Type                | Description                      |
| -------------- | ------------------- | -------------------------------- |
| **`deviceId`** | <code>string</code> | `deviceId` from `listCameras()`. |


#### SetZoomOptions

Options for `setZoom()`.

| Prop       | Type                | Description                                                                                                                                                                                                                                                                         |
| ---------- | ------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **`zoom`** | <code>number</code> | Zoom factor. `1` is the default field of view of the selected camera. On `multi` cameras, values below `1` switch to the ultra-wide lens and larger values switch to the telephoto lens when the device has one. Values are clamped to `[minZoom, maxZoom]` of the selected camera. |


#### SetTorchOptions

Options for `setTorch()`.

| Prop          | Type                 | Description               |
| ------------- | -------------------- | ------------------------- |
| **`enabled`** | <code>boolean</code> | Turn the torch on or off. |


#### BroadcastStatus

Current broadcast status, also sent with the `statusChange` event.

| Prop           | Type                                                      | Description                                                          |
| -------------- | --------------------------------------------------------- | -------------------------------------------------------------------- |
| **`state`**    | <code><a href="#broadcaststate">BroadcastState</a></code> | Lifecycle state.                                                     |
| **`relayUrl`** | <code>string</code>                                       | Relay URL of the current broadcast.                                  |
| **`path`**     | <code>string</code>                                       | Broadcast path of the current broadcast.                             |
| **`cameraId`** | <code>string</code>                                       | `deviceId` of the camera in use.                                     |
| **`muted`**    | <code>boolean</code>                                      | Whether the microphone is muted.                                     |
| **`error`**    | <code>string</code>                                       | Error message when `state` is `error`, or the last reconnect reason. |


#### StartBroadcastOptions

Options for `startBroadcast()`.

| Prop               | Type                                                                    | Description                                                                                                                                                                                | Default            |
| ------------------ | ----------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------ |
| **`relayUrl`**     | <code>string</code>                                                     | MoQ relay URL, including any auth token query parameter your relay needs. Examples: `https://relay.example.com/anon`, `https://cdn.moq.dev/anon`, or your Cloudflare MoQ relay endpoint.   |                    |
| **`path`**         | <code>string</code>                                                     | Broadcast path on the relay. Use a different path per phone, for example `match-42/cam-north` and `match-42/cam-south`, so several devices can publish to the same match at the same time. |                    |
| **`cameraId`**     | <code>string</code>                                                     | Camera to start with. Defaults to the camera selected with `setCamera()`, or the back wide camera.                                                                                         |                    |
| **`video`**        | <code>false \| <a href="#videoconfig">VideoConfig</a></code>            | Video settings, or `false` to publish audio only.                                                                                                                                          |                    |
| **`audio`**        | <code>false \| <a href="#audioconfig">AudioConfig</a></code>            | Audio settings, or `false` to publish video only.                                                                                                                                          |                    |
| **`muted`**        | <code>boolean</code>                                                    | Start with the microphone muted (silence is sent, the audio track stays live).                                                                                                             | <code>false</code> |
| **`reconnect`**    | <code>boolean</code>                                                    | Reconnect automatically when the relay connection drops. Capture keeps running while reconnecting.                                                                                         | <code>true</code>  |
| **`keepAwake`**    | <code>boolean</code>                                                    | Keep the screen awake while live (iOS idle timer, Android `FLAG_KEEP_SCREEN_ON`).                                                                                                          | <code>true</code>  |
| **`notification`** | <code><a href="#broadcastnotification">BroadcastNotification</a></code> | Android only: foreground service notification shown while live.                                                                                                                            |                    |


#### VideoConfig

Video encoder settings.

| Prop                   | Type                                                          | Description                                                                                                      | Default              |
| ---------------------- | ------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- | -------------------- |
| **`width`**            | <code>number</code>                                           | Encoded width in pixels.                                                                                         | <code>1280</code>    |
| **`height`**           | <code>number</code>                                           | Encoded height in pixels.                                                                                        | <code>720</code>     |
| **`bitrate`**          | <code>number</code>                                           | Target bitrate in bits per second.                                                                               | <code>2500000</code> |
| **`frameRate`**        | <code>number</code>                                           | Target frame rate.                                                                                               | <code>30</code>      |
| **`keyframeInterval`** | <code>number</code>                                           | Seconds between keyframes. Lower values let new viewers join faster.                                             | <code>2</code>       |
| **`codec`**            | <code><a href="#videocodec">VideoCodec</a></code>             | Video codec. `h264` is the safest choice for browser playback with `@moq/watch`.                                 | <code>'h264'</code>  |
| **`orientation`**      | <code><a href="#videoorientation">VideoOrientation</a></code> | Orientation of the encoded frames. Defaults to `landscapeRight` when `width &gt;= height`, otherwise `portrait`. |                      |


#### AudioConfig

Audio encoder settings.

| Prop             | Type                                              | Description                                | Default             |
| ---------------- | ------------------------------------------------- | ------------------------------------------ | ------------------- |
| **`codec`**      | <code><a href="#audiocodec">AudioCodec</a></code> | Audio codec.                               | <code>'opus'</code> |
| **`bitrate`**    | <code>number</code>                               | Target bitrate in bits per second.         | <code>128000</code> |
| **`sampleRate`** | <code>number</code>                               | Sample rate in Hz.                         | <code>48000</code>  |
| **`channels`**   | <code>number</code>                               | Number of channels (1 = mono, 2 = stereo). | <code>1</code>      |


#### BroadcastNotification

Android foreground service notification shown while a broadcast is live.

| Prop        | Type                | Description         | Default                                        |
| ----------- | ------------------- | ------------------- | ---------------------------------------------- |
| **`title`** | <code>string</code> | Notification title. | <code>'Live broadcast'</code>                  |
| **`text`**  | <code>string</code> | Notification text.  | <code>'Streaming camera and microphone'</code> |


#### SetMutedOptions

Options for `setMuted()`.

| Prop        | Type                 | Description                                         |
| ----------- | -------------------- | --------------------------------------------------- |
| **`muted`** | <code>boolean</code> | `true` sends silence, `false` sends the microphone. |


#### BroadcastStats

Live statistics returned by `getStats()`.

| Prop              | Type                                                      | Description                                       |
| ----------------- | --------------------------------------------------------- | ------------------------------------------------- |
| **`state`**       | <code><a href="#broadcaststate">BroadcastState</a></code> | Lifecycle state.                                  |
| **`durationMs`**  | <code>number</code>                                       | Milliseconds since the broadcast went live, or 0. |
| **`video`**       | <code><a href="#trackstate">TrackState</a></code>         | Video track state, `none` when video is disabled. |
| **`audio`**       | <code><a href="#trackstate">TrackState</a></code>         | Audio track state, `none` when audio is disabled. |
| **`reconnects`**  | <code>number</code>                                       | Number of reconnects since `startBroadcast()`.    |
| **`rttMs`**       | <code>number</code>                                       | QUIC round trip time in milliseconds.             |
| **`sendBitrate`** | <code>number</code>                                       | Estimated send rate in bits per second.           |
| **`bytesSent`**   | <code>number</code>                                       | Total bytes sent on the current connection.       |
| **`bytesLost`**   | <code>number</code>                                       | Total bytes lost on the current connection.       |
| **`packetsSent`** | <code>number</code>                                       | Packets sent on the current connection.           |
| **`packetsLost`** | <code>number</code>                                       | Packets lost on the current connection.           |


#### ShowPreviewOptions

Native camera preview position, in CSS pixels relative to the WebView.

| Prop               | Type                | Description                  | Default        |
| ------------------ | ------------------- | ---------------------------- | -------------- |
| **`x`**            | <code>number</code> | Left offset.                 |                |
| **`y`**            | <code>number</code> | Top offset.                  |                |
| **`width`**        | <code>number</code> | Preview width.               |                |
| **`height`**       | <code>number</code> | Preview height.              |                |
| **`cornerRadius`** | <code>number</code> | Corner radius in CSS pixels. | <code>0</code> |


#### PermissionStatus

Camera and microphone permission status.

| Prop             | Type                                                        | Description            |
| ---------------- | ----------------------------------------------------------- | ---------------------- |
| **`camera`**     | <code><a href="#permissionstate">PermissionState</a></code> | Camera permission.     |
| **`microphone`** | <code><a href="#permissionstate">PermissionState</a></code> | Microphone permission. |


#### MoqPermissionRequest

Options for `requestPermissions()`.

| Prop              | Type                             | Description                               |
| ----------------- | -------------------------------- | ----------------------------------------- |
| **`permissions`** | <code>MoqPermissionType[]</code> | Permissions to request. Defaults to both. |


#### PluginListenerHandle

| Prop         | Type                                      |
| ------------ | ----------------------------------------- |
| **`remove`** | <code>() =&gt; Promise&lt;void&gt;</code> |


#### BroadcastErrorEvent

Error event payload.

| Prop              | Type                 | Description                               |
| ----------------- | -------------------- | ----------------------------------------- |
| **`message`**     | <code>string</code>  | Human readable message.                   |
| **`recoverable`** | <code>boolean</code> | Whether the plugin will retry on its own. |


#### PluginVersionResult

Plugin version payload.

| Prop          | Type                | Description                                                 |
| ------------- | ------------------- | ----------------------------------------------------------- |
| **`version`** | <code>string</code> | Version identifier returned by the platform implementation. |


### Type Aliases


#### CameraPosition

Which way a camera faces.

<code>'front' | 'back' | 'external' | 'unknown'</code>


#### CameraLens

Physical lens family of a camera.

- `wide`: the main camera (about 24-28 mm equivalent).
- `ultraWide`: wide-angle lens (about 13-16 mm equivalent).
- `telephoto`: zoom lens (about 50 mm equivalent or more).
- `multi`: a logical camera that switches between several lenses as you zoom
  (iOS dual/triple camera, Android logical multi-camera). Use `setZoom()` to reach the
  ultra-wide (`zoom &lt; 1`) or telephoto lens.
- `unknown`: the platform does not report enough data to classify the lens.

<code>'wide' | 'ultraWide' | 'telephoto' | 'multi' | 'unknown'</code>


#### BroadcastState

Broadcast lifecycle state.

- `idle`: nothing is running.
- `connecting`: opening the QUIC connection to the relay.
- `live`: connected and publishing.
- `reconnecting`: the connection dropped and the plugin is retrying.
- `error`: the broadcast stopped because of an error (see `error`).

<code>'idle' | 'connecting' | 'live' | 'reconnecting' | 'error'</code>


#### VideoCodec

Video codec used for publishing.

<code>'h264' | 'h265'</code>


#### VideoOrientation

Orientation of the encoded video.

<code>'portrait' | 'portraitUpsideDown' | 'landscapeLeft' | 'landscapeRight'</code>


#### AudioCodec

Audio codec used for publishing.

<code>'opus' | 'aac'</code>


#### TrackState

Per-track publish state.

<code>'idle' | 'disabled' | 'starting' | 'active' | 'failed' | 'stopped' | 'none'</code>


#### PermissionState

<code>'prompt' | 'prompt-with-rationale' | 'granted' | 'denied'</code>


#### MoqPermissionType

Permissions that can be requested.

<code>'camera' | 'microphone'</code>

</docgen-api>
