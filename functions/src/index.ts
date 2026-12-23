import { initializeApp } from 'firebase-admin/app';

initializeApp();

export { createHousehold, deleteHousehold } from './households.js';
export { createPairingCode, redeemPairingCode, removeDevice } from './pairing.js';
export { checkOffline, onDeviceReport } from './health.js';
export { cleanSessions, relayAccess, requestLiveView } from './live.js';
