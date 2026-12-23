import { getFirestore, Timestamp } from 'firebase-admin/firestore';
import { getMessaging } from 'firebase-admin/messaging';
import { logger } from 'firebase-functions/v2';
import { onDocumentCreated } from 'firebase-functions/v2/firestore';
import { shouldNotify } from './personAlertRules.js';

/** Tells the household's viewer phones about a new person event. */
export const onPersonEvent = onDocumentCreated('households/{householdId}/events/{eventId}', async (created) => {
  const event = created.data?.data();
  if (event?.type !== 'person') return;
  const db = getFirestore();
  const household = db.doc(`households/${created.params.householdId}`);
  const cameraRef = household.collection('devices').doc(event.deviceId);
  // Kept by the server only. Its existence stops a repeated trigger notifying twice.
  const record = household.collection('notifications').doc(created.params.eventId);

  const title = await db.runTransaction(async (tx) => {
    const [camera, earlier] = [await tx.get(cameraRef), await tx.get(record)];
    const startedAt = event.startedAt as Timestamp;
    const allowed = shouldNotify(
      {
        active: camera.get('active'),
        alertsOff: camera.get('alertsOff'),
        lastAlertMs: camera.get('lastPersonAlertAt')?.toMillis(),
      },
      startedAt.toMillis(),
    );
    if (earlier.exists || !allowed) return null;
    const text = `Person seen in ${camera.get('name')}`;
    tx.create(record, { eventId: record.id, deviceId: cameraRef.id, title: text, at: Timestamp.now() });
    tx.update(cameraRef, { lastPersonAlertAt: startedAt });
    return text;
  });
  if (title) await send(household.id, record.id, title);
});

/** Only the phones of current members are looked up. */
async function send(householdId: string, eventId: string, title: string) {
  const db = getFirestore();
  const members = await db.collection(`households/${householdId}/members`).get();
  const found = await Promise.all(members.docs.map((member) => db.collection(`users/${member.id}/tokens`).get()));
  const tokens = found.flatMap((query) => query.docs);
  // There is no local stand-in for push messages, and tests must never send real ones.
  if (!tokens.length || process.env.FUNCTIONS_EMULATOR === 'true') return;

  const reply = await getMessaging().sendEachForMulticast({
    tokens: tokens.map((token) => token.id),
    // Data only: the app writes the notification, so it can keep the room name off the lock screen.
    data: { householdId, eventId, title },
    android: { priority: 'high', ttl: 10 * 60_000 },
  });
  await Promise.all(
    reply.responses.map((response, i) =>
      response.error?.code === 'messaging/registration-token-not-registered' ? tokens[i]!.ref.delete() : null,
    ),
  );
  logger.info('Person alert sent', { eventId, sent: reply.successCount, failed: reply.failureCount });
}
