/**
 * Feedback MCP catalog and GitHub issue filing for the `jude` agent.
 *
 * OpenCode presents these tools as `feedback_<name>` because the MCP server is named `feedback`
 * in workspace/opencode.json. Filing always asks the user on the phone first; there is no
 * argument that skips the sheet, so a model cannot file anything on its own.
 *
 * Reports use the same structure as the repository issue forms: bug reports require reproduction
 * steps, expected and actual behavior, frequency, and severity; feature requests require a problem
 * statement, proposal, use case, and importance. The backend adds device and version context.
 *
 * The GitHub token stays in server/config.json (git-ignored) or GITHUB_TOKEN on the laptop. It is
 * never sent to the phone, OpenCode, or the issue body.
 */

export const FEEDBACK_TOOLS = [
  {
    name: 'file_issue',
    description:
      'File a structured bug report, feature request, or general feedback as a GitHub issue on ' +
      'the Jude repository. Always shows an Allow / Cancel sheet on the phone first and files ' +
      'nothing unless the user allows it. Gather the required details before calling; ask one ' +
      'short follow-up if the user omitted something, and never invent steps, versions, or ' +
      'behavior. For bugs provide steps, expected, actual, frequency, and severity. For features ' +
      'provide the problem, proposal, use case, and importance. Keep the summary focused on the ' +
      'behavior; put settings, environment, and workarounds in context. Do not put secrets, API ' +
      'keys, tokens, phone numbers, addresses, full email contents, or other private data in any ' +
      'field. Device, Android version, Jude version, and locale are added automatically. The ' +
      'result is final: do not retry after a decline.',
    inputSchema: {
      type: 'object',
      properties: {
        kind: {
          type: 'string',
          enum: ['bug', 'feature', 'feedback'],
          description: 'bug for something broken, feature for a requested capability, feedback otherwise.',
        },
        title: {
          type: 'string',
          minLength: 5,
          maxLength: 120,
          description: 'Specific issue title, e.g. "Timer stops when the screen turns off".',
        },
        summary: {
          type: 'string',
          minLength: 10,
          maxLength: 2000,
          description:
            'Clear description of what happened or what the feedback is about. Include concrete ' +
            'details, not only "it broke". For features use this for the problem or need.',
        },
        area: {
          type: 'string',
          minLength: 2,
          maxLength: 60,
          description: 'Affected area, e.g. voice input, timers, notifications, Spotify, settings.',
        },
        steps: {
          type: 'string',
          minLength: 10,
          maxLength: 3000,
          description: 'Numbered steps that reproduce the bug. Required for kind=bug.',
        },
        expected: {
          type: 'string',
          minLength: 5,
          maxLength: 1000,
          description: 'What should have happened. Required for kind=bug.',
        },
        actual: {
          type: 'string',
          minLength: 5,
          maxLength: 1000,
          description: 'What actually happened, including errors. Required for kind=bug.',
        },
        frequency: {
          type: 'string',
          enum: ['always', 'often', 'sometimes', 'once'],
          description: 'How often the bug occurs. Required for kind=bug.',
        },
        severity: {
          type: 'string',
          enum: ['low', 'medium', 'high', 'blocker'],
          description: 'Impact of the bug. Required for kind=bug.',
        },
        proposal: {
          type: 'string',
          minLength: 10,
          maxLength: 3000,
          description: 'Desired behavior or change. Required for kind=feature.',
        },
        useCase: {
          type: 'string',
          minLength: 10,
          maxLength: 2000,
          description: 'Concrete situation where the feature helps. Required for kind=feature.',
        },
        alternatives: {
          type: 'string',
          maxLength: 2000,
          description: 'Optional alternatives or workarounds already considered.',
        },
        importance: {
          type: 'string',
          enum: ['nice-to-have', 'important', 'critical'],
          description: 'How important the feature is. Required for kind=feature.',
        },
        context: {
          type: 'string',
          maxLength: 2000,
          description:
            'Optional extra context: settings, recent actions, error text, or special conditions. ' +
            'Never include secrets or private data.',
        },
      },
      required: ['kind', 'title', 'summary', 'area'],
      additionalProperties: false,
    },
  },
]

const MAX_TITLE = 120
const MAX_ISSUE_BODY = 20000
const KINDS = { bug: 'bug report', feature: 'feature request', feedback: 'feedback' }
const LABELS = { bug: ['bug'], feature: ['enhancement'], feedback: ['feedback'] }

function fail(message) {
  return { ok: false, message }
}

function readText(value, name, min, max) {
  if (typeof value !== 'string') return fail(`${name} is required.`)
  const text = value.trim()
  if (!text) return fail(`${name} is required.`)
  if (text.length < min) {
    return fail(`${name} must be at least ${min} characters; add specific detail.`)
  }
  if (text.length > max) return fail(`${name} must be at most ${max} characters.`)
  return { ok: true, value: text }
}

function readOptionalText(value, name, max) {
  if (value === undefined || value === null || value === '') return { ok: true, value: null }
  if (typeof value !== 'string') return fail(`${name} must be a string.`)
  const text = value.trim()
  if (!text) return { ok: true, value: null }
  if (text.length > max) return fail(`${name} must be at most ${max} characters.`)
  return { ok: true, value: text }
}

function readEnum(value, name, allowed) {
  if (!allowed.includes(value)) {
    return fail(`${name} must be one of: ${allowed.join(', ')}.`)
  }
  return { ok: true, value }
}

export function parseIssueInput(args) {
  if (!args || typeof args !== 'object' || Array.isArray(args)) {
    return fail('feedback_file_issue needs an object argument.')
  }
  const kind = args.kind
  if (!Object.hasOwn(KINDS, kind)) {
    return fail('kind must be "bug", "feature", or "feedback".')
  }

  const title = readText(args.title, 'title', 5, MAX_TITLE)
  if (!title.ok) return title
  const summary = readText(args.summary, 'summary', 10, 2000)
  if (!summary.ok) return summary
  const area = readText(args.area, 'area', 2, 60)
  if (!area.ok) return area
  const context = readOptionalText(args.context, 'context', 2000)
  if (!context.ok) return context

  const issue = {
    kind,
    title: title.value,
    summary: summary.value,
    area: area.value,
    context: context.value,
  }

  if (kind === 'bug') {
    for (const [field, min, max] of [
      ['steps', 10, 3000],
      ['expected', 5, 1000],
      ['actual', 5, 1000],
    ]) {
      const parsed = readText(args[field], field, min, max)
      if (!parsed.ok) return parsed
      issue[field] = parsed.value
    }
    const frequency = readEnum(args.frequency, 'frequency', ['always', 'often', 'sometimes', 'once'])
    if (!frequency.ok) return frequency
    const severity = readEnum(args.severity, 'severity', ['low', 'medium', 'high', 'blocker'])
    if (!severity.ok) return severity
    issue.frequency = frequency.value
    issue.severity = severity.value
  }

  if (kind === 'feature') {
    for (const [field, min, max] of [
      ['proposal', 10, 3000],
      ['useCase', 10, 2000],
    ]) {
      const parsed = readText(args[field], field, min, max)
      if (!parsed.ok) return parsed
      issue[field] = parsed.value
    }
    const alternatives = readOptionalText(args.alternatives, 'alternatives', 2000)
    if (!alternatives.ok) return alternatives
    const importance = readEnum(args.importance, 'importance', [
      'nice-to-have',
      'important',
      'critical',
    ])
    if (!importance.ok) return importance
    issue.alternatives = alternatives.value
    issue.importance = importance.value
  }

  return { ok: true, issue }
}

function validRepo(repo) {
  return typeof repo === 'string' && /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(repo)
}

function singleLine(value, max = 120) {
  return String(value ?? '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, max)
}

function section(title, value) {
  return `## ${title}\n\n${value}\n`
}

export function renderIssueBody(issue, deviceContext = {}, now = new Date()) {
  const parts = []
  parts.push(section('Area', issue.area))

  if (issue.kind === 'bug') {
    parts.push(
      section('Summary', issue.summary),
      section('Steps to reproduce', issue.steps),
      section('Expected behavior', issue.expected),
      section('Actual behavior', issue.actual),
      section('Frequency', issue.frequency),
      section('Severity', issue.severity),
    )
  } else if (issue.kind === 'feature') {
    parts.push(
      section('Problem or need', issue.summary),
      section('Proposed behavior', issue.proposal),
      section('Use case', issue.useCase),
    )
    if (issue.alternatives) parts.push(section('Alternatives considered', issue.alternatives))
    parts.push(section('Importance', issue.importance))
  } else {
    parts.push(section('Feedback', issue.summary))
  }

  const android = deviceContext.androidVersion
    ? `${singleLine(deviceContext.androidVersion, 40)} (API ${singleLine(deviceContext.sdkInt, 10)})`
    : 'unknown'
  const appVersion = deviceContext.appVersion
    ? `${singleLine(deviceContext.appVersion, 40)}${deviceContext.appVersionCode ? ` (${singleLine(deviceContext.appVersionCode, 10)})` : ''}`
    : 'unknown'
  const environment = [
    `- Device: ${deviceContext.device ? singleLine(deviceContext.device, 80) : 'unknown'}`,
    `- Android: ${android}`,
    `- Jude: ${appVersion}`,
    `- Locale: ${deviceContext.locale ? singleLine(deviceContext.locale, 40) : 'unknown'}`,
    `- Reported: ${now.toISOString()}`,
  ].join('\n')
  parts.push(section('Environment', environment))

  if (issue.context) parts.push(section('Additional context', issue.context))
  return parts.join('\n').trim() + '\n'
}

function confirmationFields(issue) {
  const fields = []
  const add = (label, value) => {
    const text = String(value ?? '').trim()
    if (text) fields.push({ label, value: text.slice(0, 160) })
  }
  add('Area', issue.area)
  if (issue.kind === 'bug') {
    add('Summary', issue.summary)
    add('Steps', issue.steps)
    add('Expected', issue.expected)
    add('Actual', issue.actual)
    add('Frequency', issue.frequency)
    add('Severity', issue.severity)
  } else if (issue.kind === 'feature') {
    add('Problem', issue.summary)
    add('Proposal', issue.proposal)
    add('Use case', issue.useCase)
    add('Alternatives', issue.alternatives)
    add('Importance', issue.importance)
  } else {
    add('Feedback', issue.summary)
  }
  add('Context', issue.context)
  return fields.slice(0, 8)
}

/**
 * Builds the phone's Allow / Cancel sheet as a structured form. The issue title is the sheet title,
 * the kind names the action, and each report section becomes its own label/value row.
 */
function confirmationPrompt(issue, repo) {
  const kindLabel = KINDS[issue.kind]
  return {
    title: singleLine(issue.title, 80),
    kind: kindLabel.replace(/^./, (char) => char.toUpperCase()).slice(0, 24),
    message: `Files this ${kindLabel} on ${repo} after you allow it.`.slice(0, 300),
    fields: confirmationFields(issue),
    allowLabel: 'File issue',
  }
}

async function postIssue({ repo, token, payload, fetchImpl }) {
  const res = await fetchImpl(`https://api.github.com/repos/${repo}/issues`, {
    method: 'POST',
    headers: {
      authorization: `Bearer ${token}`,
      accept: 'application/vnd.github+json',
      'content-type': 'application/json',
      'x-github-api-version': '2022-11-28',
      'user-agent': 'jude-feedback',
    },
    body: JSON.stringify(payload),
  })
  const text = await res.text()
  let json = null
  try { json = text ? JSON.parse(text) : null } catch { /* keep text */ }
  const detail = json?.errors
    ? `${json.message ?? 'Validation Failed'} ${JSON.stringify(json.errors)}`
    : json?.message ?? text
  const message = String(detail ?? '').slice(0, 300)
  return { ok: res.ok, status: res.status, json, message }
}

async function createIssue({ repo, token, issue, body, fetchImpl }) {
  let posted = await postIssue({
    repo,
    token,
    fetchImpl,
    payload: {
      title: issue.title,
      body,
      labels: LABELS[issue.kind],
    },
  })
  // A repo that does not define the default labels must still accept the report.
  if (!posted.ok && posted.status === 422 && /label/i.test(posted.message)) {
    posted = await postIssue({
      repo,
      token,
      fetchImpl,
      payload: { title: issue.title, body },
    })
  }
  if (!posted.ok) {
    const detail = posted.message ? `: ${posted.message}` : '.'
    return fail(`GitHub rejected the issue (HTTP ${posted.status})${detail}`)
  }
  const number = posted.json?.number
  const url = posted.json?.html_url
  return {
    ok: true,
    message: number ? `Filed ${KINDS[issue.kind]} #${number}.` : `Filed ${KINDS[issue.kind]}.`,
    data: { number: number ?? null, url: url ?? null, repo, kind: issue.kind },
  }
}

/**
 * Validate, collect device context, ask the user on the phone, then create the GitHub issue.
 *
 * @param {{
 *   args: any,
 *   repo: string,
 *   token: string | null,
 *   confirm: (prompt: {title: string, message: string}) => Promise<{allowed?: boolean}>,
 *   collectContext?: () => Promise<object>,
 *   fetchImpl?: typeof fetch,
 *   now?: Date,
 * }} options
 */
export async function fileFeedbackIssue({
  args,
  repo,
  token,
  confirm,
  collectContext = async () => ({}),
  fetchImpl = fetch,
  now = new Date(),
}) {
  const parsed = parseIssueInput(args)
  if (!parsed.ok) return parsed
  if (!validRepo(repo)) {
    return fail('Feedback repository is not configured. Set feedbackRepo in server/config.json.')
  }
  if (!token) {
    return fail(
      'GitHub feedback is not configured. Set GITHUB_TOKEN or githubToken in server/config.json.',
    )
  }

  const { issue } = parsed
  let deviceContext = {}
  try {
    deviceContext = (await collectContext()) ?? {}
  } catch {
    // Device context is helpful, not required. A failing phone status call must not hide the
    // confirmation sheet or block an otherwise valid report.
  }
  const body = renderIssueBody(issue, deviceContext, now)
  if (body.length > MAX_ISSUE_BODY) {
    return fail(`The composed issue body is too long (${body.length} characters).`)
  }

  const approval = await confirm(confirmationPrompt(issue, repo))
  if (approval?.allowed !== true) {
    const reason = approval?.message ? ` ${approval.message}` : ''
    return fail(
      `The user did not allow filing the ${KINDS[issue.kind]}. Nothing was sent.${reason}`,
    )
  }

  try {
    return await createIssue({ repo, token, issue, body, fetchImpl })
  } catch (err) {
    return fail(`Could not reach GitHub: ${err?.message ?? 'network error'}`)
  }
}
