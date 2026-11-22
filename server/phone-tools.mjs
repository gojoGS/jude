/**
 * Tool catalog exposed to the `jude` agent over MCP. Names are unprefixed here; OpenCode presents
 * them as `phone_<name>` because the MCP server is named `phone` in workspace/opencode.json.
 *
 * Keep these schemas in sync with `DeviceActions` on the phone. The phone validates again before
 * executing anything; this catalog is the model-facing contract, not the security boundary.
 *
 * A tool may set `confirm: true` to make the phone show its Allow / Cancel sheet before executing.
 * The backend forwards the flag; a Cancel is returned to the model as a normal failed result.
 */
export const PHONE_TOOLS = [
  {
    name: 'set_timer',
    description:
      'Start a countdown timer owned by Jude. It fires with a notification even when the app is in ' +
      'the background or the screen is off. Returns a reminder id for cancellation.',
    inputSchema: {
      type: 'object',
      properties: {
        seconds: { type: 'integer', minimum: 1, maximum: 86400, description: 'Timer length in seconds.' },
        label: { type: 'string', maxLength: 80, description: 'Optional short label, e.g. "pasta".' },
      },
      required: ['seconds'],
      additionalProperties: false,
    },
  },
  {
    name: 'set_alarm',
    description:
      'Create a Jude-owned alarm with a notification. Uses 24-hour local time. Optional days repeat ' +
      'the alarm; 1=Sunday, 2=Monday, ... 7=Saturday (Calendar constants). Works in the background.',
    inputSchema: {
      type: 'object',
      properties: {
        hour: { type: 'integer', minimum: 0, maximum: 23 },
        minute: { type: 'integer', minimum: 0, maximum: 59 },
        label: { type: 'string', maxLength: 80 },
        days: {
          type: 'array',
          items: { type: 'integer', minimum: 1, maximum: 7 },
          description: 'Repeat days; omit for a one-time alarm.',
        },
      },
      required: ['hour', 'minute'],
      additionalProperties: false,
    },
  },
  {
    name: 'control_torch',
    description: 'Turn the phone flashlight on or off.',
    inputSchema: {
      type: 'object',
      properties: { on: { type: 'boolean' } },
      required: ['on'],
      additionalProperties: false,
    },
  },
  {
    name: 'set_volume',
    description:
      'Set a phone volume stream as a percentage of its maximum. Streams: media, ring, alarm, ' +
      'notification. Reads the level back, so the result reflects the actual level.',
    inputSchema: {
      type: 'object',
      properties: {
        stream: { type: 'string', enum: ['media', 'ring', 'alarm', 'notification'] },
        percent: { type: 'integer', minimum: 0, maximum: 100 },
      },
      required: ['stream', 'percent'],
      additionalProperties: false,
    },
  },
  {
    name: 'open_app',
    description:
      'Open an installed app by its visible name, e.g. "Spotify", "YouTube", "Settings". If the name ' +
      'matches several apps the tool returns candidates instead of guessing.',
    inputSchema: {
      type: 'object',
      properties: { name: { type: 'string', minLength: 1, maxLength: 80 } },
      required: ['name'],
      additionalProperties: false,
    },
  },
  {
    name: 'open_url',
    description: 'Open an http or https URL in the phone browser.',
    inputSchema: {
      type: 'object',
      properties: { url: { type: 'string', description: 'Absolute http(s) URL.' } },
      required: ['url'],
      additionalProperties: false,
    },
  },
  {
    name: 'device_status',
    description:
      'Read the phone state: local time, battery, charging, network, volumes, ringer mode, ' +
      'Do Not Disturb, and screen state. Use this before guessing device context.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  },
  {
    name: 'list_reminders',
    description: 'List the timers and alarms Jude has scheduled, with ids and trigger times.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  },
  {
    name: 'cancel_reminder',
    description: 'Cancel a timer or alarm by the id returned from set_timer, set_alarm, or list_reminders.',
    inputSchema: {
      type: 'object',
      properties: { id: { type: 'integer', description: 'Reminder id.' } },
      required: ['id'],
      additionalProperties: false,
    },
  },
  {
    name: 'request_confirmation',
    description:
      'Ask the user to approve a sensitive action. Shows an Allow / Cancel sheet on the phone and ' +
      'waits for the answer (about two minutes). Use it before calls, SMS, sending mail, changing ' +
      'the calendar, or creating files. Proceed only when allowed is true; if it is false, do not ' +
      'perform the action. Safe actions like timers, alarms, flashlight, and volume do not need it.',
    inputSchema: {
      type: 'object',
      properties: {
        title: {
          type: 'string',
          minLength: 1,
          maxLength: 80,
          description: 'Short action title, e.g. "Call Anna".',
        },
        message: {
          type: 'string',
          minLength: 1,
          maxLength: 300,
          description: 'One sentence telling the user what will happen.',
        },
      },
      required: ['title', 'message'],
      additionalProperties: false,
    },
    // Never confirmed again: this tool is the confirmation.
  },
]
