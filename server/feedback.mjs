/**
 * Feedback MCP catalog and GitHub issue filing for the `jude` agent.
 *
 * OpenCode presents these tools as `feedback_<name>` because the MCP server is named `feedback`
 * in workspace/opencode.json. Filing always asks the user on the phone first; there is no
 * argument that skips the sheet, so a model cannot file anything on its own.
 *
 * The GitHub token stays in server/config.json (git-ignored) or GITHUB_TOKEN on the laptop. It is
 * never sent to the phone, OpenCode, or the issue body.
 */

export const FEEDBACK_TOOLS = [
  {
    name: 'file_issue',
    description:
      'File a bug report or feature request as a GitHub issue on the Jude repository. Always ' +
      'shows an Allow / Cancel sheet on the phone first and files nothing unless the user allows ' +
      'it. Only call it when the user asks to report a problem, request a feature, or send ' +
      'feedback. Use a short specific title and a plain-language body with what happened, what ' +
      'was expected, and how to reproduce it. Never include secrets, API keys, tokens, phone ' +
      'numbers, addresses, full email contents, or other private data. The result is final: do ' +
      'not retry after a decline.',
    inputSchema: {
      type: 'object',
      properties: {
        kind: {
          type: 'string',
          enum: ['bug', 'feature'],
          description: 'bug for something broken, feature for a new capability or improvement.',
        },
        title: {
          type: 'string',
          minLength: 1,
          maxLength: 120,
          description: 'Short issue title, e.g. "Timer stops when the screen turns off".',
        },
        body: {
          type: 'string',
          minLength: 1,
          maxLength: 8000,
          description:
            'Markdown issue body. For bugs include what happened, what was expected, and steps ' +
            'to reproduce. For features describe the use case and the desired behavior.',
        },
      },
      required: ['kind', 'title', 'body'],
      additionalProperties: false,
    },
  },
]

const MAX_TITLE = 120
const MAX_BODY = 8000
const LABELS = { bug: ['bug'], feature: ['enhancement'] }

function fail(message) {
  return { ok: false, message }
}

export function parseIssueInput(args) {
  if (!args || typeof args !== 'object' || Array.isArray(args)) {
    return fail('feedback_file_issue needs an object argument.')
  }
  const kind = args.kind
  if (kind !== 'bug' && kind !== 'feature') {
    return fail('kind must be "bug" or "feature".')
  }
  const title = typeof args.title === 'string' ? args.title.trim() : ''
  if (!title) return fail('title is required.')
  if (title.length > MAX_TITLE) return fail(`title must be at most ${MAX_TITLE} characters.`)
  const body = typeof args.body === 'string' ? args.body.trim() : ''
  if (!body) return fail('body is required.')
  if (body.length > MAX_BODY) return fail(`body must be at most ${MAX_BODY} characters.`)
  return { ok: true, issue: { kind, title, body } }
}

function validRepo(repo) {
  return typeof repo === 'string' && /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(repo)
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

async function createIssue({ repo, token, issue, fetchImpl }) {
  let posted = await postIssue({
    repo,
    token,
    fetchImpl,
    payload: {
      title: issue.title,
      body: issue.body,
      labels: LABELS[issue.kind],
    },
  })
  // A repo that does not define the default labels must still accept the report.
  if (!posted.ok && posted.status === 422 && /label/i.test(posted.message)) {
    posted = await postIssue({
      repo,
      token,
      fetchImpl,
      payload: { title: issue.title, body: issue.body },
    })
  }
  if (!posted.ok) {
    const detail = posted.message ? `: ${posted.message}` : '.'
    return fail(`GitHub rejected the issue (HTTP ${posted.status})${detail}`)
  }
  const number = posted.json?.number
  const url = posted.json?.html_url
  const label = issue.kind === 'bug' ? 'bug report' : 'feature request'
  return {
    ok: true,
    message: number ? `Filed ${label} #${number}.` : `Filed ${label}.`,
    data: { number: number ?? null, url: url ?? null, repo, kind: issue.kind },
  }
}

/**
 * Validate, ask the user on the phone, then create the GitHub issue.
 *
 * @param {{
 *   args: any,
 *   repo: string,
 *   token: string | null,
 *   confirm: (prompt: {title: string, message: string}) => Promise<{allowed?: boolean}>,
 *   fetchImpl?: typeof fetch,
 * }} options
 */
export async function fileFeedbackIssue({ args, repo, token, confirm, fetchImpl = fetch }) {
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
  const kindLabel = issue.kind === 'bug' ? 'bug report' : 'feature request'
  const shortTitle = issue.title.length > 100 ? `${issue.title.slice(0, 97)}...` : issue.title
  const approval = await confirm({
    title: issue.kind === 'bug' ? 'File bug report' : 'File feature request',
    message: `Create a GitHub ${kindLabel} in ${repo}: "${shortTitle}"?`,
  })
  if (approval?.allowed !== true) {
    const reason = approval?.message ? ` ${approval.message}` : ''
    return fail(`The user did not allow filing the ${kindLabel}. Nothing was sent.${reason}`)
  }

  try {
    return await createIssue({ repo, token, issue, fetchImpl })
  } catch (err) {
    return fail(`Could not reach GitHub: ${err?.message ?? 'network error'}`)
  }
}
