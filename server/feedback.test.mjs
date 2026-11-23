import assert from 'node:assert/strict'
import test from 'node:test'
import { fileFeedbackIssue, parseIssueInput } from './feedback.mjs'

const args = {
  kind: 'bug',
  title: 'Timer stops when the screen turns off',
  body: 'Start a timer, turn the screen off, and wait. It never rings.',
}

test('parses a bug report and trims its fields', () => {
  const parsed = parseIssueInput({ ...args, title: `  ${args.title}  `, body: `  ${args.body}  ` })
  assert.equal(parsed.ok, true)
  assert.equal(parsed.issue.title, args.title)
  assert.equal(parsed.issue.body, args.body)
})

test('rejects invalid input before asking the user', async () => {
  let confirmed = false
  const result = await fileFeedbackIssue({
    args: { ...args, kind: 'question' },
    repo: 'gojoGS/jude',
    token: 'token',
    confirm: async () => {
      confirmed = true
      return { allowed: true }
    },
  })
  assert.equal(result.ok, false)
  assert.match(result.message, /kind/)
  assert.equal(confirmed, false)
})

test('denial files nothing', async () => {
  let fetched = false
  const prompts = []
  const result = await fileFeedbackIssue({
    args,
    repo: 'gojoGS/jude',
    token: 'token',
    confirm: async (prompt) => {
      prompts.push(prompt)
      return { allowed: false }
    },
    fetchImpl: async () => {
      fetched = true
      throw new Error('must not call GitHub')
    },
  })
  assert.equal(result.ok, false)
  assert.match(result.message, /did not allow/)
  assert.equal(prompts.length, 1)
  assert.match(prompts[0].message, /Timer stops/)
  assert.equal(fetched, false)
})

test('missing GitHub token fails before asking the user', async () => {
  let confirmed = false
  const result = await fileFeedbackIssue({
    args,
    repo: 'gojoGS/jude',
    token: '',
    confirm: async () => {
      confirmed = true
      return { allowed: true }
    },
  })
  assert.equal(result.ok, false)
  assert.match(result.message, /GITHUB_TOKEN/)
  assert.equal(confirmed, false)
})

test('allowed feedback creates a labelled GitHub issue', async () => {
  const requests = []
  const result = await fileFeedbackIssue({
    args,
    repo: 'gojoGS/jude',
    token: 'secret-token',
    confirm: async () => ({ allowed: true }),
    fetchImpl: async (url, init) => {
      requests.push({ url, init })
      return {
        ok: true,
        status: 201,
        text: async () =>
          JSON.stringify({
            number: 42,
            html_url: 'https://github.com/gojoGS/jude/issues/42',
          }),
      }
    },
  })

  assert.equal(result.ok, true)
  assert.equal(result.data.number, 42)
  assert.equal(requests.length, 1)
  assert.equal(requests[0].url, 'https://api.github.com/repos/gojoGS/jude/issues')
  assert.equal(requests[0].init.method, 'POST')
  assert.equal(requests[0].init.headers.authorization, 'Bearer secret-token')
  const body = JSON.parse(requests[0].init.body)
  assert.equal(body.title, args.title)
  assert.equal(body.body, args.body)
  assert.deepEqual(body.labels, ['bug'])
})

test('feature requests use the enhancement label', async () => {
  let body
  await fileFeedbackIssue({
    args: { ...args, kind: 'feature' },
    repo: 'gojoGS/jude',
    token: 'token',
    confirm: async () => ({ allowed: true }),
    fetchImpl: async (_url, init) => {
      body = JSON.parse(init.body)
      return { ok: true, status: 201, text: async () => JSON.stringify({ number: 7 }) }
    },
  })
  assert.deepEqual(body.labels, ['enhancement'])
})

test('missing default labels fall back to an unlabelled issue', async () => {
  const payloads = []
  const result = await fileFeedbackIssue({
    args,
    repo: 'gojoGS/jude',
    token: 'token',
    confirm: async () => ({ allowed: true }),
    fetchImpl: async (_url, init) => {
      const payload = JSON.parse(init.body)
      payloads.push(payload)
      if (payload.labels) {
        return {
          ok: false,
          status: 422,
          text: async () =>
            JSON.stringify({
              message: 'Validation Failed',
              errors: [{ resource: 'Issue', field: 'labels', code: 'invalid' }],
            }),
        }
      }
      return { ok: true, status: 201, text: async () => JSON.stringify({ number: 8 }) }
    },
  })
  assert.equal(result.ok, true)
  assert.equal(payloads.length, 2)
  assert.deepEqual(payloads[1], { title: args.title, body: args.body })
})

test('GitHub errors are reported without leaking the token', async () => {
  const result = await fileFeedbackIssue({
    args,
    repo: 'gojoGS/jude',
    token: 'secret-token',
    confirm: async () => ({ allowed: true }),
    fetchImpl: async () => ({
      ok: false,
      status: 403,
      text: async () => JSON.stringify({ message: 'Resource not accessible by integration' }),
    }),
  })
  assert.equal(result.ok, false)
  assert.match(result.message, /HTTP 403/)
  assert.doesNotMatch(result.message, /secret-token/)
})
