import { getFirestore, Timestamp } from 'firebase-admin/firestore';
import { getMessaging } from 'firebase-admin/messaging';
import { logger } from 'firebase-functions/v2';
import { onDocumentCreated } from 'firebase-functions/v2/firestore';
import { MOVEMENT, movementTitle, shouldNotify, shouldNotifyMovement } from './personAlertRules.js';

/** Tells the household's viewer phones about a new person or movement event. */
export const onPersonEvent = onDocumentCreated('households/{householdId}/events/{eventId}', async (created) => {
  const event = created.data?.data();
  const movement = MOVEMENT.includes(event?.type);
  // A quiet event is only listed: the network failed, or an alert has just gone.
  if (!event || (event.type !== 'person' && !movement) || event.quiet === true) return;
  const db = getFirestore();
  const household = db.doc(`households/${created.params.householdId}`);
  const cameraRef = household.collection('devices').doc(event.deviceId);
  // Kept by the server only. Its existence stops a repeated trigger notifying twice.
  const record = household.collection('notifications').doc(created.params.eventId);

  const title = await db.runTransaction(async (tx) => {
    const [camera, earlier] = [await tx.get(cameraRef), await tx.get(record)];
    const startedAt = event.startedAt as Timestamp;
    const phone = { active: camera.get('active'), alertsOff: camera.get('alertsOff') };
    const allowed = movement
      ? shouldNotifyMovement(
          { ...phone, lastAlertMs: camera.get('lastMovementAlertAt')?.toMillis(), lastRank: camera.get('lastMovementRank') },
          event.type,
          startedAt.toMillis(),
        )
      : shouldNotify({ ...phone, lastAlertMs: camera.get('lastPersonAlertAt')?.toMillis() }, startedAt.toMillis());
    if (earlier.exists || !allowed) return null;
    const name = camera.get('name') as string;
    const text = movement ? movementTitle(event.type, name, event.reason !== undefined) : `Person seen in ${name}`;
    tx.create(record, { eventId: record.id, deviceId: cameraRef.id, title: text, at: Timestamp.now() });
    const last = movement
      ? { lastMovementAlertAt: startedAt, lastMovementRank: MOVEMENT.indexOf(event.type) }
      : { lastPersonAlertAt: startedAt };
    tx.update(cameraRef, last);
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
  logger.info('Alert sent', { eventId, sent: reply.successCount, failed: reply.failureCount });
}
