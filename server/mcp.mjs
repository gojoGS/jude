/**
 * Minimal MCP Streamable HTTP server (JSON-RPC 2.0 over POST).
 *
 * Implements the subset OpenCode needs: initialize, tools/list, tools/call, ping, and the
 * `notifications/initialized` notification. Stateless: no Mcp-Session-Id, no server-initiated SSE
 * stream. GET /mcp is answered with 405, which the transport allows.
 */

const DEFAULT_PROTOCOL = '2025-06-18'

function rpcResult(id, result) {
  return { jsonrpc: '2.0', id, result }
}

function rpcError(id, code, message) {
  return { jsonrpc: '2.0', id, error: { code, message } }
}

function protocolVersion(requested) {
  // Echo the client's version when it looks like an MCP date version. The tools-only surface here
  // is compatible with the 2024-11 through 2025-11 revisions.
  if (typeof requested === 'string' && /^20\d\d-\d\d-\d\d$/.test(requested)) return requested
  return DEFAULT_PROTOCOL
}

/**
 * @param {any} message parsed JSON-RPC message
 * @param {{tools: Array, callTool: (name: string, args: any) => Promise<any>, serverInfo: any}} ctx
 * @returns {Promise<{status: number, body?: any}>} status 202 means "acknowledge, no body"
 */
export async function handleMcpMessage(message, ctx) {
  if (!message || typeof message !== 'object' || Array.isArray(message)) {
    return { status: 200, body: rpcError(null, -32600, 'Invalid Request') }
  }

  const { id, method, params } = message
  const isNotification = id === undefined || id === null

  try {
    switch (method) {
      case 'initialize':
        return {
          status: 200,
          body: rpcResult(id, {
            protocolVersion: protocolVersion(params?.protocolVersion),
            capabilities: { tools: { listChanged: false } },
            serverInfo: ctx.serverInfo,
            instructions:
              'These tools act on the user\'s Android phone. Every call returns a status: only ' +
              'claim success when ok is true. Timers, alarms, app launches and URLs are accepted ' +
              'by the system rather than verified; volume and device_status are read back.',
          }),
        }

      case 'notifications/initialized':
      case 'notifications/cancelled':
      case 'notifications/roots/list_changed':
        return { status: 202 }

      case 'ping':
        return { status: 200, body: rpcResult(id, {}) }

      case 'tools/list':
        return {
          status: 200,
          body: rpcResult(id, {
            tools: ctx.tools.map((tool) => ({
              name: tool.name,
              description: tool.description,
              inputSchema: tool.inputSchema,
            })),
          }),
        }

      case 'tools/call': {
        const name = params?.name
        const args = params?.arguments ?? {}
        if (typeof name !== 'string') {
          return { status: 200, body: rpcError(id, -32602, 'tools/call requires a tool name') }
        }
        const tool = ctx.tools.find((candidate) => candidate.name === name)
        if (!tool) {
          return { status: 200, body: rpcError(id, -32602, `unknown tool: ${name}`) }
        }
        const outcome = await ctx.callTool(name, args)
        const ok = outcome?.ok === true
        const text = [
          ok ? 'ok' : 'error',
          outcome?.message ?? '',
          outcome?.data === undefined ? '' : JSON.stringify(outcome.data),
        ]
          .filter(Boolean)
          .join('\n')
        return {
          status: 200,
          body: rpcResult(id, {
            content: [{ type: 'text', text }],
            isError: !ok,
          }),
        }
      }

      default:
        if (isNotification) return { status: 202 }
        return { status: 200, body: rpcError(id, -32601, `Method not found: ${method}`) }
    }
  } catch (err) {
    if (isNotification) return { status: 202 }
    return { status: 200, body: rpcError(id, -32603, err?.message ?? 'internal error') }
  }
}
