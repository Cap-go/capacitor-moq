import './style.css';

import { MoqBroadcaster } from '@capgo/capacitor-moq';
import { Capacitor } from '@capacitor/core';
// @capgo/capacitor-updater has no Capacitor 9 release yet. No-op stand-in for the example app until it does.
const CapacitorUpdater = {
  notifyAppReady: async () => undefined,
};

if (Capacitor.isNativePlatform()) {
  void CapacitorUpdater.notifyAppReady().catch((error) => {
    console.error('CapacitorUpdater.notifyAppReady failed', error);
  });
}

const $ = (id) => document.getElementById(id);
const output = $('plugin-output');
const cameraSelect = $('camera');
const zoom = $('zoom');
const previewBox = $('preview');
let muted = false;
let previewOn = false;

const show = (value) => {
  output.textContent = typeof value === 'string' ? value : JSON.stringify(value, null, 2);
};

const run = (fn) => async () => {
  try {
    const result = await fn();
    if (result !== undefined) show(result);
  } catch (error) {
    show(`Error: ${error?.message ?? error}`);
  }
};

async function loadCameras() {
  const { cameras } = await MoqBroadcaster.listCameras();
  cameraSelect.innerHTML = '';
  for (const camera of cameras) {
    const option = document.createElement('option');
    option.value = camera.deviceId;
    option.textContent = `${camera.label} · ${camera.lens} · zoom ${camera.minZoom}-${camera.maxZoom}`;
    cameraSelect.append(option);
  }
  return cameras;
}

async function placePreview() {
  const rect = previewBox.getBoundingClientRect();
  await MoqBroadcaster.showPreview({ x: rect.left, y: rect.top, width: rect.width, height: rect.height, cornerRadius: 12 });
}

MoqBroadcaster.addListener('statusChange', (status) => show({ event: 'statusChange', ...status }));
MoqBroadcaster.addListener('error', (event) => show({ event: 'error', ...event }));

$('permissions').addEventListener(
  'click',
  run(async () => {
    const status = await MoqBroadcaster.requestPermissions();
    await loadCameras();
    return status;
  }),
);

$('toggle-preview').addEventListener(
  'click',
  run(async () => {
    previewOn = !previewOn;
    if (previewOn) await placePreview();
    else await MoqBroadcaster.hidePreview();
    return { preview: previewOn };
  }),
);

cameraSelect.addEventListener(
  'change',
  run(() => MoqBroadcaster.setCamera({ deviceId: cameraSelect.value }).then(() => ({ camera: cameraSelect.value }))),
);

zoom.addEventListener(
  'input',
  run(async () => {
    $('zoom-value').textContent = `${Number(zoom.value).toFixed(1)}x`;
    await MoqBroadcaster.setZoom({ zoom: Number(zoom.value) });
  }),
);

$('start').addEventListener(
  'click',
  run(() =>
    MoqBroadcaster.startBroadcast({
      relayUrl: $('relay-url').value,
      path: $('path').value,
      cameraId: cameraSelect.value || undefined,
      video: { width: 1280, height: 720, bitrate: 2_500_000, frameRate: 30 },
      audio: { codec: 'opus' },
    }),
  ),
);

$('stop').addEventListener('click', run(() => MoqBroadcaster.stopBroadcast().then(() => ({ stopped: true }))));

$('mute').addEventListener(
  'click',
  run(async () => {
    muted = !muted;
    await MoqBroadcaster.setMuted({ muted });
    $('mute').textContent = muted ? 'Unmute' : 'Mute';
    return { muted };
  }),
);

$('stats').addEventListener('click', run(() => MoqBroadcaster.getStats()));

loadCameras().catch(() => undefined);
