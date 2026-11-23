import assert from 'node:assert/strict'
import test from 'node:test'
import { fileFeedbackIssue, parseIssueInput, renderIssueBody } from './feedback.mjs'

const bugArgs = {
  kind: 'bug',
  title: 'Timer stops when the screen turns off',
  summary: 'A running timer never rings after the screen turns off.',
  area: 'Timers',
  steps: '1. Start a 30 second timer.\n2. Turn the screen off.\n3. Wait 40 seconds.',
  expected: 'The timer rings at zero.',
  actual: 'No notification or sound arrives.',
  frequency: 'always',
  severity: 'high',
  context: 'Battery saver was on.',
}

const featureArgs = {
  kind: 'feature',
  title: 'Repeat the last answer aloud',
  summary: 'There is no quick way to hear the previous answer again.',
  area: 'Voice output',
  proposal: 'Add a spoken command that repeats the last sentence.',
  useCase: 'The user missed an answer while in a noisy room.',
  alternatives: 'Re-ask the question, which runs the tools again.',
  importance: 'important',
  context: null,
}

const feedbackArgs = {
  kind: 'feedback',
  title: 'Settings copy is hard to scan',
  summary: 'The settings groups are dense and the section labels do not stand out.',
  area: 'Settings',
  context: 'Seen on a small phone screen.',
}

const device = {
  device: 'Xiaomi 23030RAC7Y',
  androidVersion: '15',
  sdkInt: 35,
  appVersion: '0.1.0',
  appVersionCode: 1,
  locale: 'en-US',
}
const now = new Date('2026-11-23T10:00:00Z')

function okResponse(number, url) {
  return {
    ok: true,
    status: 201,
    text: async () => JSON.stringify({ number, html_url: url }),
  }
}

test('parses a complete bug report and trims its fields', () => {
  const parsed = parseIssueInput({
    ...bugArgs,
    title: `  ${bugArgs.title}  `,
    summary: `  ${bugArgs.summary}  `,
    area: `  ${bugArgs.area}  `,
  })
  assert.equal(parsed.ok, true)
  assert.equal(parsed.issue.title, bugArgs.title)
  assert.equal(parsed.issue.summary, bugArgs.summary)
  assert.equal(parsed.issue.area, bugArgs.area)
  assert.equal(parsed.issue.steps, bugArgs.steps)
  assert.equal(parsed.issue.context, bugArgs.context)
})

test('rejects a bug without reproduction details before asking the user', async () => {
  let confirmed = false
  const result = await fileFeedbackIssue({
    args: { ...bugArgs, steps: undefined },
    repo: 'gojoGS/jude',
    token: 'token',
    confirm: async () => {
      confirmed = true
      return { allowed: true }
    },
  })
  assert.equal(result.ok, false)
  assert.match(result.message, /steps is required/)
  assert.equal(confirmed, false)
})

test('requires kind-specific fields for features and feedback', () => {
  const noProposal = parseIssueInput({ ...featureArgs, proposal: undefined })
  assert.equal(noProposal.ok, false)
  assert.match(noProposal.message, /proposal is required/)

  const noUseCase = parseIssueInput({ ...featureArgs, useCase: undefined })
  assert.equal(noUseCase.ok, false)
  assert.match(noUseCase.message, /useCase is required/)

  const noArea = parseIssueInput({ ...feedbackArgs, area: '' })
  assert.equal(noArea.ok, false)
  assert.match(noArea.message, /area is required/)
})

test('rejects an old free-form report that has no structured fields', () => {
  const parsed = parseIssueInput({
    kind: 'bug',
    title: 'Timer stops when the screen turns off',
    body: 'It does not ring.',
  })
  assert.equal(parsed.ok, false)
  assert.match(parsed.message, /summary is required/)
})

test('denial files nothing and the confirmation carries the report form', async () => {
  let fetched = false
  const prompts = []
  const result = await fileFeedbackIssue({
    args: bugArgs,
    repo: 'gojoGS/jude',
    token: 'token',
    collectContext: async () => device,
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
  assert.equal(prompts[0].title, 'Timer stops when the screen turns off')
  assert.equal(prompts[0].kind, 'Bug report')
  assert.equal(prompts[0].allowLabel, 'File issue')
  const fields = Object.fromEntries(prompts[0].fields.map(({ label, value }) => [label, value]))
  assert.equal(fields.Area, 'Timers')
  assert.match(fields.Summary, /never rings/)
  assert.match(fields.Steps, /Start a 30 second timer/)
  assert.equal(fields.Frequency, 'always')
  assert.equal(fields.Severity, 'high')
  assert.equal(fetched, false)
})

test('feature confirmation is a structured form', async () => {
  const prompts = []
  const result = await fileFeedbackIssue({
    args: featureArgs,
    repo: 'gojoGS/jude',
    token: 'token',
    collectContext: async () => device,
    confirm: async (prompt) => {
      prompts.push(prompt)
      return { allowed: false }
    },
    fetchImpl: async () => {
      throw new Error('must not call GitHub')
    },
    now,
  })
  assert.equal(result.ok, false)
  assert.equal(prompts.length, 1)
  assert.equal(prompts[0].title, 'Repeat the last answer aloud')
  assert.equal(prompts[0].kind, 'Feature request')
  assert.equal(prompts[0].allowLabel, 'File issue')
  const fields = Object.fromEntries(prompts[0].fields.map(({ label, value }) => [label, value]))
  assert.equal(fields.Area, 'Voice output')
  assert.equal(fields.Problem, featureArgs.summary)
  assert.equal(fields.Proposal, featureArgs.proposal)
  assert.equal(fields['Use case'], featureArgs.useCase)
  assert.equal(fields.Alternatives, featureArgs.alternatives)
  assert.equal(fields.Importance, featureArgs.importance)
  assert.ok(prompts[0].fields.length <= 8)
  assert.ok(prompts[0].fields.every(({ label, value }) => label.length <= 24 && value.length <= 160))
})

test('missing GitHub token fails before asking the user or reading the phone', async () => {
  let confirmed = false
  let collected = false
  const result = await fileFeedbackIssue({
    args: bugArgs,
    repo: 'gojoGS/jude',
    token: '',
    collectContext: async () => {
      collected = true
      return device
    },
    confirm: async () => {
      confirmed = true
      return { allowed: true }
    },
  })
  assert.equal(result.ok, false)
  assert.match(result.message, /GITHUB_TOKEN/)
  assert.equal(confirmed, false)
  assert.equal(collected, false)
})

test('allowed bug report creates a structured labelled issue with context', async () => {
  const requests = []
  const result = await fileFeedbackIssue({
    args: bugArgs,
    repo: 'gojoGS/jude',
    token: 'secret-token',
    collectContext: async () => device,
    now,
    confirm: async () => ({ allowed: true }),
    fetchImpl: async (url, init) => {
      requests.push({ url, init })
      return okResponse(42, 'https://github.com/gojoGS/jude/issues/42')
    },
  })

  assert.equal(result.ok, true)
  assert.equal(result.data.number, 42)
  assert.equal(requests.length, 1)
  assert.equal(requests[0].url, 'https://api.github.com/repos/gojoGS/jude/issues')
  assert.equal(requests[0].init.method, 'POST')
  assert.equal(requests[0].init.headers.authorization, 'Bearer secret-token')
  const payload = JSON.parse(requests[0].init.body)
  assert.equal(payload.title, bugArgs.title)
  assert.deepEqual(payload.labels, ['bug'])
  assert.match(payload.body, /^## Area\n\nTimers/m)
  assert.match(payload.body, /## Steps to reproduce/)
  assert.match(payload.body, /## Expected behavior/)
  assert.match(payload.body, /## Actual behavior/)
  assert.match(payload.body, /## Frequency\n\nalways/)
  assert.match(payload.body, /## Severity\n\nhigh/)
  assert.match(payload.body, /- Device: Xiaomi 23030RAC7Y/)
  assert.match(payload.body, /- Android: 15 \(API 35\)/)
  assert.match(payload.body, /- Jude: 0.1.0 \(1\)/)
  assert.match(payload.body, /- Locale: en-US/)
  assert.match(payload.body, /- Reported: 2026-11-23T10:00:00.000Z/)
  assert.match(payload.body, /## Additional context\n\nBattery saver was on\./)
})

test('feature requests use the enhancement label and feature sections', async () => {
  let payload
  await fileFeedbackIssue({
    args: featureArgs,
    repo: 'gojoGS/jude',
    token: 'token',
    collectContext: async () => device,
    confirm: async () => ({ allowed: true }),
    fetchImpl: async (_url, init) => {
      payload = JSON.parse(init.body)
      return okResponse(7)
    },
  })
  assert.deepEqual(payload.labels, ['enhancement'])
  assert.match(payload.body, /## Problem or need/)
  assert.match(payload.body, /## Proposed behavior/)
  assert.match(payload.body, /## Use case/)
  assert.match(payload.body, /## Alternatives considered/)
  assert.match(payload.body, /## Importance\n\nimportant/)
})

test('general feedback uses the feedback label and sections', async () => {
  let payload
  await fileFeedbackIssue({
    args: feedbackArgs,
    repo: 'gojoGS/jude',
    token: 'token',
    collectContext: async () => device,
    confirm: async () => ({ allowed: true }),
    fetchImpl: async (_url, init) => {
      payload = JSON.parse(init.body)
      return okResponse(9)
    },
  })
  assert.deepEqual(payload.labels, ['feedback'])
  assert.match(payload.body, /## Feedback/)
})

test('device context failure does not block a valid report', async () => {
  let payload
  const result = await fileFeedbackIssue({
    args: bugArgs,
    repo: 'gojoGS/jude',
    token: 'token',
    collectContext: async () => {
      throw new Error('phone offline')
    },
    now,
    confirm: async () => ({ allowed: true }),
    fetchImpl: async (_url, init) => {
      payload = JSON.parse(init.body)
      return okResponse(11)
    },
  })
  assert.equal(result.ok, true)
  assert.match(payload.body, /- Device: unknown/)
  assert.match(payload.body, /- Android: unknown/)
})

test('rendered body omits optional sections that are not provided', () => {
  const parsed = parseIssueInput({ ...featureArgs, alternatives: '' })
  const body = renderIssueBody(parsed.issue, device, now)
  assert.doesNotMatch(body, /Alternatives considered/)
  assert.match(body, /## Environment/)
})

test('missing default labels fall back to an unlabelled issue', async () => {
  const payloads = []
  const result = await fileFeedbackIssue({
    args: bugArgs,
    repo: 'gojoGS/jude',
    token: 'token',
    collectContext: async () => device,
    now,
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
      return okResponse(8)
    },
  })
  assert.equal(result.ok, true)
  assert.equal(payloads.length, 2)
  assert.deepEqual(payloads[1], { title: bugArgs.title, body: payloads[0].body })
})

test('GitHub errors are reported without leaking the token', async () => {
  const result = await fileFeedbackIssue({
    args: bugArgs,
    repo: 'gojoGS/jude',
    token: 'secret-token',
    collectContext: async () => device,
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
