import { DurableObject } from 'cloudflare:workers'
import { MAILBOX } from './limits.js'

const KINDS = new Set(['pairing', 'sync'])

/**
 * One shard per 8-digit code, holding the pending messages of its pairing and sync mailboxes. It only keeps the
 * encrypted bodies a device left for another, until they are drained or expire.
 */
export class Mailbox extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env)
    ctx.storage.sql.exec(
      'CREATE TABLE IF NOT EXISTS messages (id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, recipient TEXT NOT NULL, body TEXT NOT NULL, created_at INTEGER NOT NULL)',
    )
    ctx.storage.sql.exec(
      'CREATE INDEX IF NOT EXISTS messages_by_mailbox ON messages (kind, recipient, created_at, id)',
    )
  }

  #cleanup(now) {
    this.ctx.storage.sql.exec('DELETE FROM messages WHERE created_at < ?', now - MAILBOX.ttlMillis)
  }

  /** @returns 200 when stored, 413 when the body is too big, or 429 when the mailbox is full. */
  post(kind, recipient, body) {
    if (!KINDS.has(kind)) return 400
    if (typeof body !== 'string' || body.length === 0) return 400
    if (body.length > MAILBOX.maxBodyChars) return 413
    const { sql } = this.ctx.storage
    const now = Date.now()
    this.#cleanup(now)
    const [used] = sql
      .exec(
        'SELECT COUNT(*) AS count, COALESCE(SUM(LENGTH(body)), 0) AS chars FROM messages WHERE kind = ? AND recipient = ?',
        kind,
        recipient,
      )
      .toArray()
    if (used.count >= MAILBOX.maxMessages || used.chars + body.length > MAILBOX.maxChars) return 429
    sql.exec(
      'INSERT INTO messages (kind, recipient, body, created_at) VALUES (?, ?, ?, ?)',
      kind,
      recipient,
      body,
      now,
    )
    return 200
  }

  /** @returns the oldest pending bodies for this mailbox, removing only those. */
  poll(kind, recipient) {
    if (!KINDS.has(kind)) return []
    const { sql } = this.ctx.storage
    this.#cleanup(Date.now())
    const rows = sql
      .exec(
        'SELECT id, body FROM messages WHERE kind = ? AND recipient = ? ORDER BY created_at ASC, id ASC LIMIT ?',
        kind,
        recipient,
        MAILBOX.pollLimit,
      )
      .toArray()
    if (rows.length > 0) {
      const marks = rows.map(() => '?').join(', ')
      sql.exec(
        `DELETE FROM messages WHERE id IN (${marks})`,
        ...rows.map(({ id }) => id),
      )
    }
    return rows.map(({ body }) => body)
  }
}
