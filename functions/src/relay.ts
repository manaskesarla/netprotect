import { temporaryPassword, RELAY_PASSWORD_SECONDS } from './liveRules.js';

export type IceServer = { urls: string | string[]; username?: string; credential?: string };

/**
 * The relay chosen in the server's settings. The permanent secret stays here; phones only ever
 * get a password that runs out. With nothing configured, phones connect directly or not at all.
 *
 * Self-hosted coturn: TURN_URLS (comma separated) and TURN_SECRET.
 * Cloudflare: CLOUDFLARE_TURN_KEY_ID and CLOUDFLARE_TURN_KEY_TOKEN.
 */
export async function relayServers(user: string, env = process.env): Promise<IceServer[]> {
  if (env.CLOUDFLARE_TURN_KEY_ID && env.CLOUDFLARE_TURN_KEY_TOKEN) {
    const reply = await fetch(
      `https://rtc.live.cloudflare.com/v1/turn/keys/${env.CLOUDFLARE_TURN_KEY_ID}/credentials/generate-ice-servers`,
      {
        method: 'POST',
        headers: { authorization: `Bearer ${env.CLOUDFLARE_TURN_KEY_TOKEN}`, 'content-type': 'application/json' },
        body: JSON.stringify({ ttl: RELAY_PASSWORD_SECONDS }),
      },
    );
    if (!reply.ok) throw new Error(`The relay service answered ${reply.status}`);
    return ((await reply.json()) as { iceServers: IceServer[] }).iceServers;
  }
  if (env.TURN_URLS && env.TURN_SECRET) {
    return [{ urls: env.TURN_URLS.split(','), ...temporaryPassword(env.TURN_SECRET, user, Date.now()) }];
  }
  return [];
}
