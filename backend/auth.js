import { createHash, createHmac, randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
import { transaction } from './database.js';
import { fail } from './validation.js';

export const hash = value => createHash('sha256').update(value).digest('hex');

export function digits(value) {
  return String(value ?? '').replace(/[۰-۹٠-٩]/gu, digit => String(digit.charCodeAt(0) % 16));
}

export function phoneNumber(value) {
  const phone = digits(value).trim().replace(/[\s()-]/g, '').replace(/^(?:0098|\+98|98|0)/, '+98');
  if (!/^\+989\d{9}$/.test(phone)) fail(400, 'invalid_phone');
  return phone;
}

const otpCodeCount = 1_000_000;

export function authentication(db, { otpSecret, sendOtp, now = Date.now, generateCode = () => randomInt(otpCodeCount), ttl = 180_000, resend = 30_000 }) {
  const digest = (phone, code) => createHmac('sha256', otpSecret).update(`${phone}:${code}`).digest('hex');
  const formatCode = value => String(value).padStart(6, '0');
  return {
    async request(value) {
      const phone = phoneNumber(value);
      const { code, signature } = transaction(db, () => {
        const previous = db.prepare('SELECT resend,digest FROM otp WHERE phone=?').get(phone);
        if (previous?.resend > now()) fail(429, 'otp_wait');
        const draw = generateCode();
        let code = formatCode(draw);
        if (previous?.digest === digest(phone, code)) {
          const replacement = randomInt(otpCodeCount - 1);
          code = formatCode(replacement < draw ? replacement : replacement + 1);
        }
        const signature = digest(phone, code);
        db.prepare(`INSERT INTO otp(phone,digest,expires,resend) VALUES (?,?,?,?)
          ON CONFLICT(phone) DO UPDATE SET digest=excluded.digest,expires=excluded.expires,resend=excluded.resend,attempts=0`)
          .run(phone, signature, now() + ttl, now() + resend);
        return { code, signature };
      });
      try {
        await sendOtp(phone, code);
      } catch {
        db.prepare('DELETE FROM otp WHERE phone=? AND digest=?').run(phone, signature);
        fail(503, 'otp_delivery');
      }
      return { expiresIn: ttl / 1000, resendIn: resend / 1000 };
    },
    verify(value, input) {
      const phone = phoneNumber(value);
      const code = digits(input).trim();
      const result = transaction(db, () => {
        const otp = db.prepare('SELECT * FROM otp WHERE phone=?').get(phone);
        if (!otp || otp.expires <= now()) return { error: 'otp_expired' };
        if (otp.attempts >= 5) return { error: 'otp_locked' };
        if (!/^\d{6}$/.test(code) || !timingSafeEqual(Buffer.from(otp.digest), Buffer.from(digest(phone, code)))) {
          db.prepare('UPDATE otp SET attempts=attempts+1 WHERE phone=?').run(phone);
          return { error: 'otp_invalid' };
        }
        db.prepare('DELETE FROM otp WHERE phone=?').run(phone);
        db.prepare("INSERT OR IGNORE INTO accounts(phone,role,name) VALUES (?, 'customer', '')").run(phone);
        const account = db.prepare('SELECT id,phone,name,email,role FROM accounts WHERE phone=?').get(phone);
        const token = randomBytes(32).toString('hex');
        db.prepare('INSERT INTO sessions(token_hash,account_id) VALUES (?,?)').run(hash(token), account.id);
        return { token, account };
      });
      if (result.error) fail(400, result.error);
      return result;
    },
  };
}

export function smsSender(env, development) {
  if (development) return async (phone, code) => console.log(`DEV OTP ${phone}: ${code}`);
  if (!env.SMS_IR_KEY || !Number(env.SMS_IR_TEMPLATE)) throw new Error('Set SMS_IR_KEY and SMS_IR_TEMPLATE');
  return async (phone, code) => {
    const response = await fetch('https://api.sms.ir/v1/send/verify', {
      method: 'POST', signal: AbortSignal.timeout(10_000),
      headers: { 'Content-Type': 'application/json', 'X-API-KEY': env.SMS_IR_KEY },
      body: JSON.stringify({ mobile: `0${phone.slice(3)}`, templateId: Number(env.SMS_IR_TEMPLATE),
        parameters: [{ name: env.SMS_IR_PARAMETER ?? 'CODE', value: code }] }),
    });
    if (!response.ok || (await response.json()).status !== 1) throw new Error('SMS.ir rejected the request');
  };
}
