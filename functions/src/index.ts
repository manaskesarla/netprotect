import { initializeApp } from 'firebase-admin/app';

initializeApp();

export { createHousehold, deleteHousehold } from './households.js';
