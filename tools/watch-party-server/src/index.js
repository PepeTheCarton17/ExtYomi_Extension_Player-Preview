import { MAILBOX } from './limits.js'

export { Directory } from './directory.js'
export { Mailbox } from './mailbox.js'
export { Room } from './room.js'

const PATH = /^\/v1\/(host|join|accept)\/([0-9a-f]{32})(?:\/([0-9a-f]{32}))?$/
const MAILBOX_PATH = /^\/(pairing|sync)\/([0-9]{8})\/([^/]+)$/

/**
 * The keys are optional, separated by commas, so an old one can go on working until everybody updates. Whoever takes
 * the app apart can find its key: it keeps others away, but the limits are what protects the server.
 */
function hasKey(request, env) {
  const keys = env.APP_KEYS?.split(',').map((key) => key.trim()).filter(Boolean) ?? []
  return keys.length === 0 || keys.includes(request.headers.get('X-App-Key'))
}

/** Browsers always say where they come from, and the app isn't one. */
const isApp = (request) => !request.headers.has('Origin')

async function isWithinLimit(request, env) {
  const { success } = await env.CONNECTIONS.limit({ key: request.headers.get('CF-Connecting-IP') ?? 'local' })
  return success
}

async function isWithinMailboxLimit(request, env) {
  if (typeof env.MAILBOX_REQUESTS?.limit !== 'function') return true
  const { success } = await env.MAILBOX_REQUESTS.limit({ key: request.headers.get('CF-Connecting-IP') ?? 'local' })
  return success
}

/** A non-negative integer from the environment, or the built-in limit when it's missing or not a valid number. */
function limitFrom(value, fallback) {
  if (typeof value !== 'string' && typeof value !== 'number') return fallback
  if (typeof value === 'string' && value.trim() === '') return fallback
  const parsed = Number(value)
  return Number.isSafeInteger(parsed) && parsed >= 0 ? parsed : fallback
}

const mailboxError = (code) =>
  new Response(code, {
    status: 429,
    headers: { 'Content-Type': 'text/plain', 'X-ExtYomi-Error': code },
  })

async function listRooms(request, env) {
  if (request.method !== 'GET' || !isApp(request)) return new Response(null, { status: 400 })
  if (!(await isWithinLimit(request, env))) return new Response(null, { status: 429 })
  return Response.json({ rooms: await env.DIRECTORY.getByName('rooms').list() })
}

/** Device sync mailboxes: raw ciphertext is posted to one recipient and drained by it later. */
async function handleMailbox(request, env, kind, code, encodedRecipient) {
  if (!isApp(request)) return new Response(null, { status: 400 })
  if (request.method !== 'GET' && request.method !== 'POST') {
    return new Response(null, { status: 405, headers: { Allow: 'GET, POST' } })
  }
  let recipient
  try {
    recipient = decodeURIComponent(encodedRecipient)
  } catch {
    return new Response(null, { status: 400 })
  }
  if (recipient.length === 0 || recipient.length > MAILBOX.maxRecipientChars) return new Response(null, { status: 400 })
  if (!(await isWithinMailboxLimit(request, env))) return mailboxError('busy')
  const globalLimit = limitFrom(env.MAILBOX_DAILY_LIMIT, MAILBOX.globalDaily)
  const codeLimit = limitFrom(env.MAILBOX_CODE_DAILY_LIMIT, MAILBOX.codeDaily)
  if ((await env.DIRECTORY.getByName('quota').consumeMailbox(code, globalLimit, codeLimit)) === 'daily') {
    return mailboxError('daily_limit')
  }
  const mailbox = env.MAILBOXES.getByName(code)
  if (request.method === 'GET') return Response.json(await mailbox.poll(kind, recipient))
  if (Number(request.headers.get('Content-Length')) > MAILBOX.maxBodyChars * 4) return new Response(null, { status: 413 })
  const body = await request.text()
  if (body.length === 0) return new Response(null, { status: 400 })
  if (body.length > MAILBOX.maxBodyChars) return new Response(null, { status: 413 })
  const status = await mailbox.post(kind, recipient, body)
  return status === 200 ? Response.json({}) : new Response(null, { status })
}

export default {
  /** Whatever isn't valid ends here, so it never wakes a room. */
  async fetch(request, env) {
    if (!hasKey(request, env)) return new Response(null, { status: 401 })
    const { pathname } = new URL(request.url)
    if (pathname === '/health') return new Response('ok')
    if (pathname === '/v1/rooms') return listRooms(request, env)
    const mailbox = MAILBOX_PATH.exec(pathname)
    if (mailbox) return handleMailbox(request, env, mailbox[1], mailbox[2], mailbox[3])
    const [, role, roomId, pairing] = PATH.exec(pathname) ?? []
    const secret = request.headers.get('X-Room-Secret')
    const isValid = role === 'accept' ? pairing : role && !pairing && (role === 'join' || secret?.length >= 32)
    if (!isValid || !isApp(request) || request.headers.get('Upgrade') !== 'websocket') return new Response(null, { status: 400 })
    if (!(await isWithinLimit(request, env))) return new Response(null, { status: 429 })
    return env.ROOMS.getByName(roomId).fetch(request)
  },
}
