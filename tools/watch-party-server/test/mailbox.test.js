import assert from 'node:assert/strict'
import { after, before, test } from 'node:test'
import { unstable_startWorker } from 'wrangler'

let worker

before(async () => {
  worker = await unstable_startWorker({ config: 'wrangler.jsonc', dev: { server: { port: 0 }, inspector: false } })
})

after(() => worker.dispose())

const url = (path) => `http://localhost${path}`
const get = (path, headers = {}) => worker.fetch(url(path), { headers })
const post = (path, body, headers = { 'Content-Type': 'application/json' }) =>
  worker.fetch(url(path), { method: 'POST', body, headers })

async function drain(path) {
  const response = await get(path)
  assert.equal(response.status, 200)
  return response.json()
}

test('a mailbox stores raw bodies and drains them oldest first', async () => {
  const path = '/pairing/11111111/device-a'
  const bodies = ['first ciphertext', '{"cipher":"second"}', '  spaced as sent  ']
  for (const body of bodies) {
    const response = await post(path, body)
    assert.equal(response.status, 200)
    assert.deepEqual(await response.json(), {})
  }
  assert.deepEqual(await drain(path), bodies)
  assert.deepEqual(await drain(path), [])
})

test('recipients, codes and kinds are kept apart', async () => {
  await post('/pairing/22222222/device-a', 'pair a')
  await post('/pairing/22222222/device-b', 'pair b')
  await post('/pairing/33333333/device-a', 'other code')
  await post('/sync/22222222/device-a', 'sync a')
  assert.deepEqual(await drain('/sync/22222222/device-a'), ['sync a'])
  assert.deepEqual(await drain('/pairing/33333333/device-a'), ['other code'])
  assert.deepEqual(await drain('/pairing/22222222/device-b'), ['pair b'])
  assert.deepEqual(await drain('/pairing/22222222/device-a'), ['pair a'])
  assert.deepEqual(await drain('/pairing/22222222/device-b'), [])
})

test('an encoded recipient is decoded the same on post and poll', async () => {
  const path = '/pairing/44444444/phone%20with%20spaces%2F1'
  assert.equal((await post(path, 'ciphertext')).status, 200)
  assert.deepEqual(await drain('/pairing/44444444/phone%20with%20spaces%2f1'), ['ciphertext'])
  assert.deepEqual(await drain(path), [])
})

test('only GET and POST are allowed on mailboxes', async () => {
  for (const method of ['PUT', 'DELETE', 'PATCH']) {
    const response = await worker.fetch(url('/sync/55555555/device-a'), { method })
    assert.equal(response.status, 405)
  }
})

test('browsers and invalid mailbox paths are refused', async () => {
  assert.equal(
    (await post('/pairing/66666666/device-a', 'ciphertext', { origin: 'https://example.com' })).status,
    400,
  )
  assert.equal((await get('/sync/66666666/device-a', { origin: 'https://example.com' })).status, 400)
  assert.equal((await get('/pairing/1234567/device-a')).status, 400)
  assert.equal((await get('/pairing/123456789/device-a')).status, 400)
  assert.equal((await get('/pairing/66666666/')).status, 400)
  assert.equal((await post(`/pairing/66666666/${'r'.repeat(129)}`, 'ciphertext')).status, 400)
  assert.equal((await get('/pairing/66666666/%E0%A4%A')).status, 400)
  assert.equal((await post('/pairing/66666666/device-a', '')).status, 400)
  assert.deepEqual(await drain('/pairing/66666666/device-a'), [])
})

test('a body over the size limit is rejected', async () => {
  const path = '/sync/77777777/device-a'
  assert.equal((await post(path, 'x'.repeat(800_001))).status, 413)
  assert.deepEqual(await drain(path), [])
})

test('a mailbox holds at most 32 messages and drains at most 16 at once', async () => {
  const path = '/pairing/88888888/device-a'
  for (let i = 0; i < 32; i++) assert.equal((await post(path, `m${i}`)).status, 200)
  assert.equal((await post(path, 'overflow')).status, 429)
  assert.deepEqual(
    await drain(path),
    Array.from({ length: 16 }, (_, i) => `m${i}`),
  )
  assert.deepEqual(
    await drain(path),
    Array.from({ length: 16 }, (_, i) => `m${i + 16}`),
  )
  assert.deepEqual(await drain(path), [])
})

test('a mailbox holds at most 600000 characters in total', async () => {
  const path = '/sync/99999999/device-a'
  assert.equal((await post(path, 'x'.repeat(400_000))).status, 200)
  assert.equal((await post(path, 'y'.repeat(200_001))).status, 429)
  assert.equal((await post(path, 'y'.repeat(200_000))).status, 200)
  assert.equal((await post(path, 'z')).status, 429)
  assert.deepEqual(
    (await drain(path)).map((body) => body.length),
    [400_000, 200_000],
  )
})
