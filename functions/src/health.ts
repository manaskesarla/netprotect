import { FieldValue, getFirestore, Timestamp, type DocumentReference } from 'firebase-admin/firestore';
import { onDocumentUpdated } from 'firebase-functions/v2/firestore';
import { onSchedule } from 'firebase-functions/v2/scheduler';
import { lowBattery, OFFLINE_AFTER_MS, startedOverheating } from './alerts.js';

function newEvent(device: DocumentReference, type: 'offline' | 'overheat' | 'low_battery', extra: object = {}) {
  const household = device.parent.parent!;
  const event = household.collection('events').doc();
  return {
    reference: event,
    data: {
      version: 1,
      eventId: event.id,
      householdId: household.id,
      deviceId: device.id,
      type,
      startedAt: Timestamp.now(),
      endedAt: null,
      confidence: 1,
      clipId: null,
      ...extra,
    },
  };
}

/** Turns changes in a phone's reports into events. */
export const onDeviceReport = onDocumentUpdated('households/{householdId}/devices/{deviceId}', async (change) => {
  const reference = change.data!.after.ref;
  await getFirestore().runTransaction(async (tx) => {
    // The current record, so two quick changes can't both raise the same alert.
    const device = (await tx.get(reference)).data();
    if (!device?.active) return;
    const before = change.data!.before.get('health');
    const after = change.data!.after.get('health');
    const updates: Record<string, unknown> = {};

    const battery = lowBattery(device.batteryAlerted ?? [], after?.batteryPercent, after?.charging);
    if (battery.alerted.join() !== (device.batteryAlerted ?? []).join()) updates.batteryAlerted = battery.alerted;
    if (battery.alert !== null) {
      const event = newEvent(reference, 'low_battery', { batteryPercent: after.batteryPercent });
      tx.create(event.reference, event.data);
    }

    if (startedOverheating(before, after)) {
      const event = newEvent(reference, 'overheat');
      tx.create(event.reference, event.data);
    }

    // Reports are back.
    if (device.offlineEventId && device.status !== 'offline') {
      tx.update(reference.parent.parent!.collection('events').doc(device.offlineEventId), { endedAt: Timestamp.now() });
      updates.offlineEventId = FieldValue.delete();
    }

    if (Object.keys(updates).length) tx.update(reference, updates);
  });
});

/** A phone that has been silent for 3 minutes is offline. Raises one event, not one a minute. */
export const checkOffline = onSchedule('every 1 minutes', async () => {
  const db = getFirestore();
  const limit = Timestamp.fromMillis(Date.now() - OFFLINE_AFTER_MS);
  const silent = await db.collectionGroup('devices').where('active', '==', true).where('lastSeenAt', '<', limit).get();

  for (const found of silent.docs) {
    if (found.get('status') === 'offline') continue;
    await db.runTransaction(async (tx) => {
      const device = await tx.get(found.ref);
      // It may have reported, or been removed, since the search.
      if (!device.get('active') || device.get('status') === 'offline' || device.get('lastSeenAt') >= limit) return;
      const event = newEvent(found.ref, 'offline');
      tx.create(event.reference, event.data);
      tx.update(found.ref, { status: 'offline', offlineEventId: event.reference.id });
    });
  }
});
