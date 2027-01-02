import assert from 'node:assert/strict'
import { after, before, test } from 'node:test'
import { unstable_startWorker } from 'wrangler'

let worker

before(async () => {
  const bindings = {
    MAILBOX_DAILY_LIMIT: { type: 'plain_text', value: '3' },
    MAILBOX_CODE_DAILY_LIMIT: { type: 'plain_text', value: '2' },
  }
  worker = await unstable_startWorker({
    config: 'wrangler.jsonc',
    bindings,
    dev: { server: { port: 0 }, inspector: false, persist: false },
  })
})

after(() => worker.dispose())

const url = (path) => `http://localhost${path}`
const post = (path, body) =>
  worker.fetch(url(path), { method: 'POST', body, headers: { 'Content-Type': 'application/json' } })
const get = (path) => worker.fetch(url(path))

async function assertDailyLimit(response) {
  assert.equal(response.status, 429)
  assert.equal(response.headers.get('X-ExtYomi-Error'), 'daily_limit')
  assert.equal(response.headers.get('Content-Type'), 'text/plain')
  assert.equal(await response.text(), 'daily_limit')
}

test('the code limit and then the global daily limit answer 429 daily_limit', async () => {
  const firstCode = '/pairing/11111111/device-a'
  assert.equal((await post(firstCode, 'a1')).status, 200)
  assert.equal((await post(firstCode, 'a2')).status, 200)
  await assertDailyLimit(await post(firstCode, 'a3'))
  await assertDailyLimit(await get(firstCode))

  const secondCode = '/sync/22222222/device-a'
  assert.equal((await post(secondCode, 'b1')).status, 200)
  await assertDailyLimit(await post(secondCode, 'b2'))

  const health = await get('/health')
  assert.equal(health.status, 200)
  assert.equal(await health.text(), 'ok')
})
