#!/usr/bin/env node
/**
 * Jude backend: OpenCode bridge + Soniox temporary key minter.
 *
 * Runs on the laptop, reachable over Tailscale only. The phone never holds the long-lived Soniox
 * key and never sees the OpenCode server password.
 *
 *   phone ──HTTP(+bearer)──> jude-backend ──HTTP(basic)──> opencode serve (child, loopback)
 *                            └──HTTP(bearer)──> api.soniox.com (temporary keys)
 *
 * Endpoints (bearer token except GET /health):
 *   GET  /health
 *   POST /attachments  { name, mime, data(base64) } -> { id, name, mime, size }
 *   GET  /attachments/:id -> the stored bytes
 *   POST /soniox/key   { usageType: "stt" | "tts", clientRef? } -> { apiKey, expiresAt }
 *   POST /chat         { conversationId?, text, attachmentId? | attachment?: {name,mime,data} } -> SSE
 *   POST /chat/cancel  { conversationId? }
 *   POST /conversation/reset { conversationId? }
 *   GET  /conversations -> { conversations: [{ id, sessionID, title, updatedAt, messages }] }
 *   PUT  /conversations/:id  phone pushes its transcript snapshot (last-writer-wins by updatedAt)
 *   DELETE /conversations/:id removes the transcript and OpenCode session mapping
 *   GET  /device/stream  phone opens this SSE channel; receives {type:"call",...}
 *   POST /device/result  phone returns {callId, ok, message, data}
 *   POST /mcp             MCP Streamable HTTP (loopback only) -> phone_* tools for OpenCode
 *   POST /mcp             MCP Streamable HTTP on feedbackMcpPort -> feedback_* tools
 *
 * Config: server/config.json (git-ignored); see config.example.json.
 */
import { createServer } from 'node:http'
import { spawn } from 'node:child_process'
import { createHash, randomUUID } from 'node:crypto'
import { createReadStream, existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { PHONE_TOOLS } from './phone-tools.mjs'
import { FEEDBACK_TOOLS, fileFeedbackIssue } from './feedback.mjs'
import { handleMcpMessage } from './mcp.mjs'

const here = dirname(fileURLToPath(import.meta.url))
const configPath = join(here, 'config.json')
const statePath = join(here, 'state.json')

if (!existsSync(configPath)) {
  console.error(`missing ${configPath}; copy config.example.json and fill it in`)
  process.exit(1)
}

const config = JSON.parse(readFileSync(configPath, 'utf8'))
const PORT = Number(config.port ?? 8787)
const BIND = config.bind ?? '127.0.0.1'
const TOKEN = String(config.token ?? '')
const WORKSPACE = config.workspace ?? process.cwd()
const OC_PORT = Number(config.opencodePort ?? 4097)
const OC_BASE = `http://127.0.0.1:${OC_PORT}`
const MCP_PORT = Number(config.mcpPort ?? 8788)
const FEEDBACK_MCP_PORT = Number(config.feedbackMcpPort ?? 8789)
const FEEDBACK_REPO = String(config.feedbackRepo ?? 'gojoGS/jude')
const GITHUB_TOKEN = String(process.env.GITHUB_TOKEN ?? config.githubToken ?? '').trim()
const ATTACHMENTS_DIR = String(config.attachmentsDir ?? join(here, 'attachments'))
const MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024
// Transcript snapshots mirror the phone's ConversationStore caps, so a pull can never grow past
// what the app itself keeps locally.
const MAX_CONVERSATION_ID_CHARS = 128
const MAX_MESSAGES = 200
const MAX_MESSAGE_CHARS = 20000
const MAX_TITLE_CHARS = 200
const MAX_CHIP_CHARS = 400
const MAX_CHIP_KIND_CHARS = 24
const MAX_CHIP_SUMMARY_CHARS = 300
const MAX_CHIP_FIELDS = 8
const MAX_CHIP_FIELD_LABEL_CHARS = 24
const MAX_CHIP_FIELD_VALUE_CHARS = 160
const MAX_CHIP_NOTE_CHARS = 200
mkdirSync(ATTACHMENTS_DIR, { recursive: true })

if (!TOKEN) {
  console.error('config.token is required (shared secret the phone sends)')
  process.exit(1)
}

const state = existsSync(statePath)
  ? JSON.parse(readFileSync(statePath, 'utf8'))
  : { conversations: {} }
if (!state.attachments) state.attachments = {}

function saveState() {
  writeFileSync(statePath, JSON.stringify(state, null, 2))
}

// ------------------------------------------------------- transcript snapshots

function boundedString(value, max) {
  return typeof value === 'string' ? value.slice(0, max) : ''
}

/**
 * Accepts the flat message JSON the phone already writes (`attachment` name plus the
 * attachmentMime/Size/Id siblings), so a snapshot round-trips without schema translation.
 */
function sanitizeMessage(raw) {
  if (!raw || typeof raw !== 'object') return null
  const text = boundedString(raw.text, MAX_MESSAGE_CHARS)

  let name = ''
  let mime = ''
  let size = 0
  let attachmentId = ''
  if (typeof raw.attachment === 'string') {
    name = raw.attachment.trim()
    mime = boundedString(raw.attachmentMime, 120)
    size = Number(raw.attachmentSize)
    attachmentId = boundedString(raw.attachmentId, 64)
  } else if (raw.attachment && typeof raw.attachment === 'object') {
    name = String(raw.attachment.name ?? '').trim()
    mime = boundedString(raw.attachment.mime, 120)
    size = Number(raw.attachment.size)
    attachmentId = boundedString(raw.attachment.id, 64)
  }
  name = name.slice(0, 120)
  if (!Number.isFinite(size) || size < 0) size = 0

  let chip = null
  if (raw.chip && typeof raw.chip === 'object') {
    const chipText = boundedString(raw.chip.text, MAX_CHIP_CHARS).trim()
    if (chipText) {
      chip = { text: chipText, ok: raw.chip.ok === true }
      // Legacy paragraph detail from transcripts written before structured chip details.
      const detail = boundedString(raw.chip.detail, MAX_CHIP_CHARS).trim()
      if (detail) chip.detail = detail
      const kind = boundedString(raw.chip.kind, MAX_CHIP_KIND_CHARS).trim()
      if (kind) chip.kind = kind
      const summary = boundedString(raw.chip.summary, MAX_CHIP_SUMMARY_CHARS).trim()
      if (summary) chip.summary = summary
      if (Array.isArray(raw.chip.fields)) {
        const fields = raw.chip.fields
          .slice(0, MAX_CHIP_FIELDS)
          .map((field) => {
            if (!field || typeof field !== 'object') return null
            const label = boundedString(field.label, MAX_CHIP_FIELD_LABEL_CHARS).trim()
            const value = boundedString(field.value, MAX_CHIP_FIELD_VALUE_CHARS).trim()
            return label && value ? { label, value } : null
          })
          .filter(Boolean)
        if (fields.length) chip.fields = fields
      }
      const note = boundedString(raw.chip.note, MAX_CHIP_NOTE_CHARS).trim()
      if (note) chip.note = note
    }
  }
  if (!text.trim() && !name && !chip) return null

  const message = { fromUser: raw.fromUser === true, text }
  if (name) {
    message.attachment = name
    if (mime) message.attachmentMime = mime
    if (size > 0) message.attachmentSize = Math.trunc(size)
    // Only content-addressed ids resolve through GET /attachments/:id.
    if (/^[a-f0-9]{64}$/.test(attachmentId)) message.attachmentId = attachmentId
  }
  if (chip) message.chip = chip
  return message
}

function normalizeConversation(id, body) {
  const source =
    body && typeof body === 'object' && body.conversation && typeof body.conversation === 'object'
      ? body.conversation
      : body
  if (!source || typeof source !== 'object') throw new Error('conversation snapshot required')
  const updatedAt = Number(source.updatedAt)
  if (!Number.isFinite(updatedAt) || updatedAt <= 0) throw new Error('updatedAt required')
  const title = boundedString(source.title, MAX_TITLE_CHARS).trim() || 'New conversation'
  const messages = (Array.isArray(source.messages) ? source.messages : [])
    .slice(-MAX_MESSAGES)
    .map(sanitizeMessage)
    .filter(Boolean)
  return { id, title, updatedAt: Math.trunc(updatedAt), messages }
}

function log(...args) {
  console.log(new Date().toISOString(), ...args)
}

// ---------------------------------------------------------------- Soniox key

function longLivedSonioxKey() {
  if (process.env.SONIOX_API_KEY) return process.env.SONIOX_API_KEY.trim()
  const file = config.localProperties ?? join(here, '..', 'local.properties')
  if (!existsSync(file)) return null
  for (const line of readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = line.match(/^\s*soniox\.apiKey\s*=\s*(.+)$/)
    if (m) return m[1].trim()
  }
  return null
}

async function mintSonioxKey(usageType, clientRef) {
  const key = longLivedSonioxKey()
  if (!key) throw new Error('no long-lived Soniox key configured (SONIOX_API_KEY or local.properties)')
  const usage = usageType === 'tts' ? 'tts_rt' : 'transcribe_websocket'
  const body = {
    usage_type: usage,
    expires_in_seconds: 60,
    single_use: true,
    max_session_duration_seconds: usage === 'tts_rt' ? 300 : 300,
  }
  if (clientRef) body.client_reference_id = String(clientRef).slice(0, 200)
  const res = await fetch('https://api.soniox.com/v1/auth/temporary-api-key', {
    method: 'POST',
    headers: { authorization: `Bearer ${key}`, 'content-type': 'application/json' },
    body: JSON.stringify(body),
  })
  const text = await res.text()
  if (!res.ok) throw new Error(`Soniox ${res.status}: ${text.slice(0, 300)}`)
  const json = JSON.parse(text)
  return { apiKey: json.api_key, expiresAt: json.expires_at, usageType: usage }
}

// ------------------------------------------------------------ device channel

/**
 * One phone connection. SSE carries backend -> phone calls; the phone answers with
 * POST /device/result. Nothing listens on the phone, so this survives NAT and mobile data.
 */
let device = null
const pendingCalls = new Map()
const CALL_TIMEOUT_MS = 8000
// Confirmation prompts are answered by a person, so they get the phone sheet's own ~120 s budget.
const CONFIRM_TIMEOUT_MS = 125000
const CONFIRM_TOOLS = new Set(['request_confirmation'])

function failPendingCalls(reason) {
  for (const [callId, pending] of pendingCalls) {
    clearTimeout(pending.timer)
    pendingCalls.delete(callId)
    pending.resolve({ ok: false, message: reason })
  }
}

function openDeviceStream(req, res) {
  if (device) {
    log('replacing previous device stream')
    try { device.res.end() } catch { /* ignore */ }
    failPendingCalls('phone reconnected before answering')
    device = null
  }

  res.writeHead(200, {
    'content-type': 'text/event-stream',
    'cache-control': 'no-cache',
    connection: 'keep-alive',
    'x-accel-buffering': 'no',
  })
  res.write(': connected\n\n')

  const entry = { res, since: new Date().toISOString() }
  device = entry
  const send = (payload) => {
    if (device !== entry) return false
    try {
      res.write(`data: ${JSON.stringify(payload)}\n\n`)
      return true
    } catch {
      return false
    }
  }
  send({ type: 'hello', server: 'jude-backend' })

  const heartbeat = setInterval(() => {
    if (device !== entry) return
    try { res.write(': ping\n\n') } catch { /* close handler cleans up */ }
  }, 20000)

  res.on('close', () => {
    clearInterval(heartbeat)
    if (device === entry) device = null
    log('device disconnected')
    failPendingCalls('phone disconnected before answering')
  })
  log('device connected')
}

function callDeviceTool(tool, args) {
  return new Promise((resolve) => {
    if (!device) {
      log(`device call ${tool}: phone not connected`)
      return resolve({
        ok: false,
        message: 'Phone not connected. Open the Jude app on the phone and keep it in the foreground.',
      })
    }
    const definition = PHONE_TOOLS.find((candidate) => candidate.name === tool)
    const confirm = definition?.confirm === true
    const timeoutMs = confirm || CONFIRM_TOOLS.has(tool) ? CONFIRM_TIMEOUT_MS : CALL_TIMEOUT_MS
    log(`device call ${tool}${confirm ? ' (confirm)' : ''}`)
    const callId = randomUUID()
    const timer = setTimeout(() => {
      pendingCalls.delete(callId)
      resolve({ ok: false, message: `Phone did not answer ${tool} within ${timeoutMs / 1000} seconds.` })
    }, timeoutMs)
    pendingCalls.set(callId, { resolve, timer, tool })

    let sent = false
    try {
      sent = device.res.write(
        `data: ${JSON.stringify({ type: 'call', callId, tool, args, confirm })}\n\n`,
      )
    } catch {
      sent = false
    }
    if (!sent) {
      clearTimeout(timer)
      pendingCalls.delete(callId)
      resolve({ ok: false, message: 'Phone connection is not writable.' })
    }
  })
}

function finishDeviceCall(body) {
  const callId = String(body.callId ?? '')
  const pending = pendingCalls.get(callId)
  if (!pending) return false
  clearTimeout(pending.timer)
  pendingCalls.delete(callId)
  pending.resolve({
    ok: body.ok === true,
    message: String(body.message ?? ''),
    data: body.data,
  })
  return true
}

async function collectFeedbackContext() {
  const context = {}
  try {
    const outcome = await callDeviceTool('device_status', {})
    if (outcome?.ok && outcome.data && typeof outcome.data === 'object') {
      for (const key of [
        'device',
        'androidVersion',
        'sdkInt',
        'appVersion',
        'appVersionCode',
        'locale',
      ]) {
        if (outcome.data[key] !== undefined && outcome.data[key] !== null) {
          context[key] = outcome.data[key]
        }
      }
    }
  } catch {
    // Context is optional; the report still needs the user's confirmation.
  }
  return context
}

function callFeedbackTool(name, args) {
  if (name !== 'file_issue') {
    return Promise.resolve({ ok: false, message: `unknown feedback tool: ${name}` })
  }
  log(`feedback call ${name} kind=${String(args?.kind ?? '?')}`)
  return fileFeedbackIssue({
    args,
    repo: FEEDBACK_REPO,
    token: GITHUB_TOKEN || null,
    collectContext: collectFeedbackContext,
    // The GitHub write gets its own Allow / Cancel sheet every time. A missing phone is a
    // decline, not an implicit allow.
    confirm: async (prompt) => {
      const outcome = await callDeviceTool('request_confirmation', prompt)
      return {
        allowed: outcome?.data?.allowed === true,
        message: outcome?.ok ? '' : outcome?.message,
      }
    },
  })
}

// ---------------------------------------------------------- OpenCode server

let ocPassword = null
let ocChild = null
let stopping = false
let toolsReady = false

function startOpencode() {
  if (stopping) return
  log(`starting opencode serve on 127.0.0.1:${OC_PORT} (cwd=${WORKSPACE})`)
  // Pin the password instead of scraping it from stdout: newer builds omit the line in some
  // modes, and a missing password makes every API call look like a dead server.
  const password = randomUUID()
  const child = spawn(
    config.opencodeCommand ?? 'opencode',
    ['serve', '--hostname', '127.0.0.1', '--port', String(OC_PORT)],
    {
      cwd: WORKSPACE,
      stdio: ['ignore', 'pipe', 'pipe'],
      env: { ...process.env, OPENCODE_PASSWORD: password, OPENCODE_SERVER_PASSWORD: password },
    },
  )
  ocPassword = password
  ocChild = child
  connectEvents()
  void waitForTools()
  const onData = (buf) => {
    const text = buf.toString()
    for (const line of text.split(/\r?\n/)) {
      if (line.trim()) log('[opencode]', line.trim())
      const m = line.match(/server password (\S+)/)
      // Older builds print a generated password; prefer it if it differs.
      if (m) ocPassword = m[1]
    }
  }
  child.stdout.on('data', onData)
  child.stderr.on('data', onData)
  child.on('exit', (code) => {
    log(`opencode exited code=${code}`)
    ocPassword = null
    ocChild = null
    toolsReady = false
    if (!stopping) setTimeout(startOpencode, 2000)
  })
}

function ocAuth() {
  return 'Basic ' + Buffer.from(`opencode:${ocPassword}`).toString('base64')
}

async function oc(method, path, body) {
  if (!ocPassword) throw new Error('OpenCode server not ready')
  const res = await fetch(`${OC_BASE}${path}`, {
    method,
    headers: { authorization: ocAuth(), 'content-type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await res.text()
  let json = null
  try { json = text ? JSON.parse(text) : null } catch { /* keep text */ }
  return { ok: res.ok, status: res.status, json, text }
}

// The first prompt after a restart can land before MCP catalogs are loaded; the model then
// sees no phone or Google tools and answers "not available". Wait for the servers the agent
// needs instead of racing them.
const REQUIRED_MCP = ['phone']
const OPTIONAL_MCP = ['google-workspace', 'feedback']
const OPTIONAL_MCP_GRACE_MS = 5000

async function waitForTools(timeoutMs = 45000) {
  if (toolsReady) return true
  const started = Date.now()
  const deadline = started + timeoutMs
  while (Date.now() < deadline) {
    if (!ocPassword) {
      await new Promise((r) => setTimeout(r, 500))
      continue
    }
    try {
      const res = await oc('GET', '/api/mcp')
      const servers = res.json?.data ?? []
      const byName = new Map(servers.map((s) => [s.name, s]))
      const requiredUp = REQUIRED_MCP.every(
        (name) => byName.get(name)?.status?.status === 'connected',
      )
      if (requiredUp) {
        const configured = OPTIONAL_MCP.filter((name) => byName.has(name))
        const optionalUp = configured.every(
          (name) => byName.get(name)?.status?.status === 'connected',
        )
        if (optionalUp) {
          toolsReady = true
          log(`MCP tools ready: ${[...REQUIRED_MCP, ...configured].join(', ')}`)
          return true
        }
        // An optional server that is present but still connecting gets the full timeout;
        // one that is not configured at all must not delay phone-only use.
        if (configured.length === 0 && Date.now() - started >= OPTIONAL_MCP_GRACE_MS) {
          toolsReady = true
          log(`MCP tools ready: ${REQUIRED_MCP.join(', ')} (optional servers not configured)`)
          return true
        }
      }
    } catch {
      // server may still be starting
    }
    await new Promise((r) => setTimeout(r, 500))
  }
  if (!toolsReady) {
    try {
      const res = await oc('GET', '/api/mcp')
      const servers = res.json?.data ?? []
      const phoneUp = servers.find((s) => s.name === 'phone')?.status?.status === 'connected'
      if (phoneUp) {
        toolsReady = true
        log('MCP phone tools ready; optional servers did not connect in time')
        return true
      }
    } catch {
      // fall through
    }
  }
  log(`MCP tools not ready after ${timeoutMs}ms`)
  return false
}

// ------------------------------------------------------------------- events

let eventsConnected = false
const activeTurns = new Map() // conversationId -> turn

function sendSse(turn, payload) {
  if (turn.closed) return
  turn.res.write(`data: ${JSON.stringify(payload)}\n\n`)
}

function finishTurn(turn, payload) {
  if (turn.closed) return
  sendSse(turn, payload)
  turn.closed = true
  turn.res.end()
  activeTurns.delete(turn.conversationId)
  log(`turn done conversation=${turn.conversationId} session=${turn.sessionID} chars=${turn.text.length}`)
}

function onEvent(event) {
  const data = event.data ?? {}
  const sessionID = data.sessionID
  if (!sessionID) return
  for (const turn of activeTurns.values()) {
    if (turn.sessionID !== sessionID || turn.closed) continue
    switch (event.type) {
      case 'session.text.delta':
        if (typeof data.delta === 'string' && data.delta.length) {
          turn.text += data.delta
          sendSse(turn, { type: 'delta', text: data.delta })
        }
        break
      case 'session.execution.succeeded':
        finishTurn(turn, { type: 'done', text: turn.text })
        break
      case 'session.execution.failed':
        finishTurn(turn, {
          type: 'error',
          message: data.error?.message ?? 'agent execution failed',
          text: turn.text,
        })
        break
      case 'session.execution.interrupted':
        finishTurn(turn, { type: 'cancelled', text: turn.text })
        break
      default:
        break
    }
  }
}

async function connectEvents() {
  if (stopping) return
  try {
    const res = await fetch(`${OC_BASE}/api/event`, { headers: { authorization: ocAuth() } })
    if (!res.ok) throw new Error(`event stream HTTP ${res.status}`)
    eventsConnected = true
    log('event stream connected')
    const reader = res.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      let idx
      while ((idx = buffer.indexOf('\n\n')) >= 0) {
        const frame = buffer.slice(0, idx)
        buffer = buffer.slice(idx + 2)
        const dataLines = frame
          .split(/\r?\n/)
          .filter((l) => l.startsWith('data:'))
          .map((l) => l.slice(5).trimStart())
        if (!dataLines.length) continue
        try {
          const event = JSON.parse(dataLines.join('\n'))
          if (event && event.type) onEvent(event)
        } catch {
          // ignore malformed frames
        }
      }
    }
    throw new Error('event stream ended')
  } catch (err) {
    eventsConnected = false
    if (!stopping) {
      log(`event stream error: ${err.message}; reconnecting in 2s`)
      setTimeout(connectEvents, 2000)
    }
  }
}

// ---------------------------------------------------------------- sessions

const sessionLocks = new Map()

async function ensureSession(conversationId) {
  const existing = state.conversations[conversationId]?.sessionID
  if (existing) return existing
  if (sessionLocks.has(conversationId)) return sessionLocks.get(conversationId)

  const pending = (async () => {
    const res = await oc('POST', '/api/session', {
      location: { directory: WORKSPACE },
      agent: config.agent ?? 'jude',
    })
    if (!res.ok || !res.json?.data?.id) {
      throw new Error(`session create failed: ${res.status} ${res.text.slice(0, 200)}`)
    }
    const sessionID = res.json.data.id
    state.conversations[conversationId] = { sessionID, created: new Date().toISOString() }
    saveState()
    log(`created session ${sessionID} for conversation=${conversationId}`)
    return sessionID
  })()
  sessionLocks.set(conversationId, pending)
  try {
    return await pending
  } finally {
    sessionLocks.delete(conversationId)
  }
}

// ------------------------------------------------------------------- HTTP

function readJson(req) {
  return new Promise((resolve, reject) => {
    let body = ''
    req.on('data', (chunk) => {
      body += chunk
      // Attachments travel as Base64 inside /chat; 8 MiB of file bytes is ~11 MiB of JSON.
      if (body.length > 16 * 1024 * 1024) {
        reject(new Error('body too large'))
        req.destroy()
      }
    })
    req.on('end', () => {
      if (!body) return resolve({})
      try { resolve(JSON.parse(body)) } catch (err) { reject(err) }
    })
    req.on('error', reject)
  })
}

function json(res, status, payload) {
  const text = JSON.stringify(payload)
  res.writeHead(status, { 'content-type': 'application/json', 'content-length': Buffer.byteLength(text) })
  res.end(text)
}

function authorized(req) {
  const header = req.headers.authorization ?? ''
  return header === `Bearer ${TOKEN}`
}

const server = createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host ?? 'localhost'}`)
  try {
    if (req.method === 'GET' && url.pathname === '/health') {
      return json(res, 200, {
        ok: true,
        opencode: Boolean(ocPassword),
        tools: toolsReady,
        events: eventsConnected,
        phone: Boolean(device),
        feedback: Boolean(GITHUB_TOKEN),
        pendingCalls: pendingCalls.size,
        conversations: Object.keys(state.conversations).length,
      })
    }

    if (!authorized(req)) return json(res, 401, { error: 'unauthorized' })

    if (req.method === 'POST' && url.pathname === '/attachments') {
      const body = await readJson(req)
      const name = String(body.name ?? 'attachment').slice(0, 120)
      const mime = String(body.mime ?? 'application/octet-stream').slice(0, 120)
      const data = String(body.data ?? '')
      if (!data) return json(res, 400, { error: 'attachment data required' })
      if (data.length > 12 * 1024 * 1024) return json(res, 413, { error: 'attachment too large' })
      if (!/^[A-Za-z0-9+/]*={0,2}$/.test(data)) {
        return json(res, 400, { error: 'attachment data must be base64' })
      }
      const bytes = Buffer.from(data, 'base64')
      if (!bytes.length) return json(res, 400, { error: 'attachment is empty' })
      if (bytes.length > MAX_ATTACHMENT_BYTES) return json(res, 413, { error: 'attachment too large' })

      // Content-addressed: re-sending the same file (or from a second device) costs no storage.
      const id = createHash('sha256').update(bytes).digest('hex')
      let meta = state.attachments[id]
      if (!meta) {
        writeFileSync(join(ATTACHMENTS_DIR, id), bytes)
        meta = {
          id,
          name,
          mime,
          size: bytes.length,
          sha256: id,
          created: new Date().toISOString(),
        }
        state.attachments[id] = meta
        saveState()
        log(`stored attachment ${id} (${bytes.length} bytes)`)
      }
      return json(res, 200, { id: meta.id, name: meta.name, mime: meta.mime, size: meta.size })
    }

    if (req.method === 'GET' && url.pathname.startsWith('/attachments/')) {
      const id = decodeURIComponent(url.pathname.slice('/attachments/'.length))
      if (!/^[a-f0-9]{64}$/.test(id)) return json(res, 400, { error: 'bad attachment id' })
      const meta = state.attachments[id]
      if (!meta) return json(res, 404, { error: 'attachment not found' })
      const filePath = join(ATTACHMENTS_DIR, id)
      if (!existsSync(filePath)) return json(res, 410, { error: 'attachment bytes missing' })
      const stat = statSync(filePath)
      const safeName = String(meta.name).replace(/["\\\r\n]/g, '_')
      res.writeHead(200, {
        'content-type': meta.mime,
        'content-length': stat.size,
        'content-disposition': `inline; filename="${safeName}"; filename*=UTF-8''${encodeURIComponent(meta.name)}`,
        'cache-control': 'private, max-age=31536000, immutable',
      })
      return createReadStream(filePath).pipe(res)
    }

    if (req.method === 'GET' && url.pathname === '/device/stream') {
      return openDeviceStream(req, res)
    }

    if (req.method === 'POST' && url.pathname === '/device/result') {
      const body = await readJson(req)
      const matched = finishDeviceCall(body)
      return json(res, matched ? 200 : 404, matched ? { ok: true } : { error: 'unknown callId' })
    }

    if (req.method === 'POST' && url.pathname === '/soniox/key') {
      const body = await readJson(req)
      const minted = await mintSonioxKey(body.usageType, body.clientRef)
      return json(res, 200, minted)
    }

    if (req.method === 'POST' && url.pathname === '/chat') {
      const body = await readJson(req)
      const conversationId = String(body.conversationId ?? 'default')
      const text = String(body.text ?? '').trim()

      // Attachments are addressed by id when uploaded ahead of the turn; legacy clients may still
      // inline Base64. OpenCode receives a data URL either way and keeps no file of its own.
      let attachment = null
      if (body.attachmentId) {
        const id = String(body.attachmentId)
        if (!/^[a-f0-9]{64}$/.test(id)) return json(res, 400, { error: 'bad attachment id' })
        const meta = state.attachments[id]
        if (!meta) return json(res, 404, { error: 'attachment not found' })
        const filePath = join(ATTACHMENTS_DIR, id)
        if (!existsSync(filePath)) return json(res, 410, { error: 'attachment bytes missing' })
        const data = readFileSync(filePath).toString('base64')
        attachment = { uri: `data:${meta.mime};base64,${data}`, name: meta.name }
      } else if (body.attachment && typeof body.attachment === 'object') {
        const name = String(body.attachment.name ?? 'attachment').slice(0, 120)
        const mime = String(body.attachment.mime ?? 'application/octet-stream').slice(0, 120)
        const data = String(body.attachment.data ?? '')
        if (data) {
          if (data.length > 12 * 1024 * 1024) {
            return json(res, 413, { error: 'attachment too large' })
          }
          if (!/^[A-Za-z0-9+/]*={0,2}$/.test(data)) {
            return json(res, 400, { error: 'attachment data must be base64' })
          }
          attachment = { uri: `data:${mime};base64,${data}`, name }
        }
      }
      if (!text && !attachment) return json(res, 400, { error: 'text or attachment required' })
      if (activeTurns.has(conversationId)) return json(res, 409, { error: 'turn already running' })

      if (!(await waitForTools())) {
        return json(res, 503, { error: 'assistant tools are still starting' })
      }

      const sessionID = await ensureSession(conversationId)
      res.writeHead(200, {
        'content-type': 'text/event-stream',
        'cache-control': 'no-cache',
        connection: 'keep-alive',
      })
      res.write(': connected\n\n')
      const turn = { conversationId, sessionID, res, text: '', closed: false }
      activeTurns.set(conversationId, turn)
      sendSse(turn, { type: 'start', sessionID })

      const promptBody = { text: text || 'Please look at the attached file.' }
      if (attachment) promptBody.files = [attachment]
      const prompt = await oc('POST', `/api/session/${sessionID}/prompt`, promptBody)
      if (!prompt.ok) {
        finishTurn(turn, {
          type: 'error',
          message: `prompt rejected: ${prompt.status} ${prompt.text.slice(0, 200)}`,
        })
      }
      return
    }

    if (req.method === 'POST' && url.pathname === '/chat/cancel') {
      const body = await readJson(req)
      const conversationId = String(body.conversationId ?? 'default')
      const turn = activeTurns.get(conversationId)
      if (!turn) return json(res, 404, { error: 'no active turn' })
      await oc('POST', `/api/session/${turn.sessionID}/interrupt`, {})
      finishTurn(turn, { type: 'cancelled', text: turn.text })
      return json(res, 200, { ok: true })
    }

    if (req.method === 'GET' && url.pathname === '/conversations') {
      const entries = Object.entries(state.conversations)
      const conversations = await Promise.all(
        entries.map(async ([id, meta]) => {
          // The phone's pushed title is the fallback; OpenCode's title wins once a session exists.
          let title = typeof meta.title === 'string' && meta.title ? meta.title : null
          if (meta.sessionID) {
            try {
              const info = await oc('GET', `/api/session/${meta.sessionID}`)
              if (info.ok) title = info.json?.data?.title ?? title
            } catch {
              // A missing OpenCode session should not hide the phone's local conversation.
            }
          }
          return {
            id,
            sessionID: meta.sessionID ?? null,
            title,
            updatedAt: Number.isFinite(meta.updatedAt) ? meta.updatedAt : 0,
            messages: Array.isArray(meta.messages) ? meta.messages : [],
          }
        }),
      )
      return json(res, 200, { conversations })
    }

    const conversationPath = url.pathname.match(/^\/conversations\/([^/]+)$/)
    if (conversationPath && req.method === 'PUT') {
      const id = decodeURIComponent(conversationPath[1]).trim()
      if (!id || id.length > MAX_CONVERSATION_ID_CHARS) {
        return json(res, 400, { error: 'invalid conversation id' })
      }
      const body = await readJson(req)
      let snapshot
      try {
        snapshot = normalizeConversation(id, body)
      } catch (err) {
        return json(res, 400, { error: err.message })
      }
      // The state entry also holds sessionID/created; the spread preserves the OpenCode mapping.
      const existing = state.conversations[id] ?? {}
      const storedAt = Number.isFinite(existing.updatedAt) ? existing.updatedAt : 0
      if (storedAt > 0 && snapshot.updatedAt < storedAt) {
        // Last-writer-wins by client clock: an older snapshot is acknowledged but not applied.
        return json(res, 200, { ok: true, applied: false, id, updatedAt: storedAt })
      }
      state.conversations[id] = {
        ...existing,
        title: snapshot.title,
        updatedAt: snapshot.updatedAt,
        messages: snapshot.messages,
      }
      saveState()
      return json(res, 200, { ok: true, applied: true, id, updatedAt: snapshot.updatedAt })
    }

    if (conversationPath && req.method === 'DELETE') {
      const id = decodeURIComponent(conversationPath[1]).trim()
      if (!id || id.length > MAX_CONVERSATION_ID_CHARS) {
        return json(res, 400, { error: 'invalid conversation id' })
      }
      // Same semantics as /conversation/reset: the transcript and its session mapping go together.
      if (state.conversations[id]) {
        delete state.conversations[id]
        saveState()
      }
      return json(res, 200, { ok: true, id })
    }
    if (req.method === 'POST' && url.pathname === '/conversation/reset') {
      const body = await readJson(req)
      const conversationId = String(body.conversationId ?? 'default')
      delete state.conversations[conversationId]
      saveState()
      return json(res, 200, { ok: true })
    }

    return json(res, 404, { error: 'not found' })
  } catch (err) {
    log(`request error: ${err.stack ?? err.message}`)
    if (!res.headersSent) json(res, 500, { error: err.message })
    else res.end()
  }
})

// MCP endpoints are loopback-only: OpenCode runs beside this process, the phone never calls them.
function mcpRequestHandler({ tools, callTool, serverInfo, instructions }) {
  return async (req, res) => {
    try {
      // Loopback-only by design; reject browser origins and non-loopback Host headers so a web
      // page cannot drive actions through CSRF or DNS rebinding.
      if (req.headers.origin) return json(res, 403, { error: 'browser origins are not allowed' })
      const host = String(req.headers.host ?? '')
      if (host && !/^(127\.0\.0\.1|localhost)(:\d+)?$/.test(host)) {
        return json(res, 403, { error: 'loopback only' })
      }
      if (req.method === 'GET') {
        res.writeHead(405, { allow: 'POST' })
        return res.end()
      }
      if (req.method === 'DELETE') {
        res.writeHead(200)
        return res.end()
      }
      if (req.method !== 'POST') {
        res.writeHead(405, { allow: 'POST' })
        return res.end()
      }
      if (!String(req.headers['content-type'] ?? '').toLowerCase().startsWith('application/json')) {
        return json(res, 415, { error: 'application/json required' })
      }
      let message
      try {
        message = await readJson(req)
      } catch (err) {
        return json(res, 400, { jsonrpc: '2.0', id: null, error: { code: -32700, message: err.message } })
      }
      const outcome = await handleMcpMessage(message, { tools, callTool, serverInfo, instructions })
      if (outcome.status === 202) {
        res.writeHead(202)
        return res.end()
      }
      return json(res, outcome.status, outcome.body)
    } catch (err) {
      log(`mcp error: ${err.stack ?? err.message}`)
      if (!res.headersSent) json(res, 500, { error: err.message })
      else res.end()
    }
  }
}

const mcpServer = createServer(
  mcpRequestHandler({
    tools: PHONE_TOOLS,
    callTool: callDeviceTool,
    serverInfo: { name: 'jude-phone', version: '0.1.0' },
    instructions:
      'These tools act on the user\'s Android phone. Every call returns a status: only claim ' +
      'success when ok is true. Timers, alarms, app launches and URLs are accepted by the system ' +
      'rather than verified; volume and device_status are read back.',
  }),
)

const feedbackMcpServer = createServer(
  mcpRequestHandler({
    tools: FEEDBACK_TOOLS,
    callTool: callFeedbackTool,
    serverInfo: { name: 'jude-feedback', version: '0.1.0' },
    instructions:
      'This tool files bug reports and feature requests as GitHub issues on the Jude repository. ' +
      'The user must allow each issue on the phone; file nothing after a decline. Only claim an ' +
      'issue was filed when ok is true, and use the returned issue URL or number.',
  }),
)

server.listen(PORT, BIND, () => {
  log(`jude-backend listening on http://${BIND}:${PORT}`)
  log(`workspace=${WORKSPACE}`)
})

mcpServer.on('error', (err) => log(`MCP server error: ${err.message}`))

mcpServer.listen(MCP_PORT, '127.0.0.1', () => {
  log(`MCP phone tools on http://127.0.0.1:${MCP_PORT}/mcp (${PHONE_TOOLS.length} tools)`)
})

feedbackMcpServer.on('error', (err) => log(`feedback MCP server error: ${err.message}`))

feedbackMcpServer.listen(FEEDBACK_MCP_PORT, '127.0.0.1', () => {
  log(
    `MCP feedback tools on http://127.0.0.1:${FEEDBACK_MCP_PORT}/mcp ` +
      `(${FEEDBACK_TOOLS.length} tool, repo=${FEEDBACK_REPO}, github=${GITHUB_TOKEN ? 'configured' : 'missing token'})`,
  )
})

startOpencode()

function shutdown() {
  stopping = true
  log('shutting down')
  for (const turn of activeTurns.values()) {
    try { finishTurn(turn, { type: 'error', message: 'backend shutting down' }) } catch { /* ignore */ }
  }
  server.close()
  mcpServer.close()
  feedbackMcpServer.close()
  if (ocChild) {
    // Windows needs a tree kill; a plain kill orphans the Bun-based serve process and blocks the port.
    if (process.platform === 'win32') {
      spawn('taskkill', ['/pid', String(ocChild.pid), '/T', '/F'], { stdio: 'ignore' })
    } else {
      ocChild.kill()
    }
  }
  setTimeout(() => process.exit(0), 800)
}

process.on('SIGINT', shutdown)
process.on('SIGTERM', shutdown)
