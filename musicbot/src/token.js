import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const TTL = 7 * 24 * 60 * 60 * 1000;

/** 웹 링크에 넣는 서명된 토큰. 비밀 키는 데이터 폴더에 한 번 만들어 두고 계속 쓴다. */
export class Tokens {
  constructor(dataDir) {
    fs.mkdirSync(dataDir, { recursive: true });
    const file = path.join(dataDir, 'secret');
    if (!fs.existsSync(file)) fs.writeFileSync(file, crypto.randomBytes(32), { mode: 0o600 });
    this.key = fs.readFileSync(file);
  }

  #sign(body) { return crypto.createHmac('sha256', this.key).update(body).digest(); }

  create(guildId, userId, now = Date.now()) {
    const body = `${guildId}.${userId}.${now + TTL}`;
    return `${body}.${this.#sign(body).toString('base64url')}`;
  }

  verify(token, now = Date.now()) {
    const parts = String(token ?? '').split('.');
    if (parts.length !== 4) return null;
    const [guildId, userId, expires, sig] = parts;
    const given = Buffer.from(sig, 'base64url');
    const expected = this.#sign(`${guildId}.${userId}.${expires}`);
    if (given.length !== expected.length || !crypto.timingSafeEqual(given, expected)) return null;
    return Number(expires) > now ? { guildId, userId } : null;
  }
}
