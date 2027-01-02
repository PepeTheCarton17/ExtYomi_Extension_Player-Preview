/** A room only exchanges short messages, so none of this is reached by normal use. */
export const LIMITS = {
  maxGuests: 40,
  maxMessageBytes: 70 * 1024,
  bytesPerSecond: 64 * 1024,
  burstBytes: 512 * 1024,
  /**
   * Cloudflare counts messages, whatever their size. The app only sends one when somebody does something, so this is
   * for whoever would use the server for something else all day. The host passes on to each guest what all the others
   * do: in a room of 8 where everybody reacts without a pause, it takes more than ten minutes to get here.
   */
  messages: {
    guest: { perSecond: 1, burst: 600 },
    end: { perSecond: 3, burst: 5_000 },
    host: { perSecond: 1, burst: 600 },
  },
  maxListings: 200,
  /** The host repeats its listing before this, so what is older was left by a room that didn't close well. */
  listingMillis: 15 * 60_000,
  /** How long a room waits for its host to come back. */
  hostAbsenceMillis: 90_000,
  /** How long a guest waits for the host to answer. */
  pairingMillis: 10_000,
}

/** Device sync mailboxes: only ciphertext is kept, briefly, and each mailbox has a small ceiling. */
export const MAILBOX = {
  /** How long a message waits for its device before it is dropped. */
  ttlMillis: 15 * 60_000,
  /** Most messages waiting in one mailbox (kind + code + recipient). */
  maxMessages: 32,
  /** Most characters waiting in one mailbox, all its messages together. */
  maxChars: 600_000,
  /** Largest single body accepted, in characters. */
  maxBodyChars: 800_000,
  /** Most messages returned by one poll; only those are removed. */
  pollLimit: 16,
  /** Longest recipient accepted after decoding, in characters. */
  maxRecipientChars: 128,
  /** Most mailbox requests across all codes per UTC day, below the free plan's 100,000 daily requests. */
  globalDaily: 75_000,
  /** Most mailbox requests for one 8-digit sync code per UTC day. */
  codeDaily: 20_000,
}

/** What a connection can still send. It's a plain object, so that it can be kept with the connection. */
export const newBudget = (role) => ({
  bytes: LIMITS.burstBytes,
  messages: LIMITS.messages[role].burst,
  updatedAt: Date.now(),
})

/** @returns what is left after a message of `size` bytes, or null when it's too much. */
export function spend(budget, role, size) {
  const { perSecond, burst } = LIMITS.messages[role]
  const now = Date.now()
  const seconds = (now - budget.updatedAt) / 1000
  const bytes = Math.min(LIMITS.burstBytes, budget.bytes + seconds * LIMITS.bytesPerSecond) - size
  const messages = Math.min(burst, budget.messages + seconds * perSecond) - 1
  return size > LIMITS.maxMessageBytes || bytes < 0 || messages < 0 ? null : { bytes, messages, updatedAt: now }
}
