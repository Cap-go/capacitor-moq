import { WebPlugin } from '@capacitor/core';

import type {
  BroadcastStats,
  BroadcastStatus,
  ListCamerasResult,
  MoqBroadcasterPlugin,
  PermissionStatus,
  PluginVersionResult,
} from './definitions';

const NATIVE_ONLY =
  'MoqBroadcaster publishes from native iOS and Android only. On the web, use @moq/publish from moq-dev/moq.';

export class MoqBroadcasterWeb extends WebPlugin implements MoqBroadcasterPlugin {
  async listCameras(): Promise<ListCamerasResult> {
    return { cameras: [] };
  }

  async setCamera(): Promise<void> {
    throw this.unavailable(NATIVE_ONLY);
  }

  async setZoom(): Promise<void> {
    throw this.unavailable(NATIVE_ONLY);
  }

  async setTorch(): Promise<void> {
    throw this.unavailable(NATIVE_ONLY);
  }

  async startBroadcast(): Promise<BroadcastStatus> {
    throw this.unavailable(NATIVE_ONLY);
  }

  async stopBroadcast(): Promise<void> {
    return;
  }

  async setMuted(): Promise<void> {
    throw this.unavailable(NATIVE_ONLY);
  }

  async getStatus(): Promise<BroadcastStatus> {
    return { state: 'idle', muted: false };
  }

  async getStats(): Promise<BroadcastStats> {
    return { state: 'idle', durationMs: 0, video: 'none', audio: 'none', reconnects: 0 };
  }

  async showPreview(): Promise<void> {
    throw this.unavailable(NATIVE_ONLY);
  }

  async hidePreview(): Promise<void> {
    return;
  }

  async checkPermissions(): Promise<PermissionStatus> {
    return { camera: 'prompt', microphone: 'prompt' };
  }

  async requestPermissions(): Promise<PermissionStatus> {
    throw this.unavailable(NATIVE_ONLY);
  }

  async getPluginVersion(): Promise<PluginVersionResult> {
    return { version: 'web' };
  }
}
