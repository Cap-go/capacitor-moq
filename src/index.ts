import { registerPlugin } from '@capacitor/core';

import type { MoqBroadcasterPlugin } from './definitions';

const MoqBroadcaster = registerPlugin<MoqBroadcasterPlugin>('MoqBroadcaster', {
  web: () => import('./web').then((m) => new m.MoqBroadcasterWeb()),
});

export * from './definitions';
export { MoqBroadcaster };
