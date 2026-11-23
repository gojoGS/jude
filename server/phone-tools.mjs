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
      'Do Not Disturb, screen state, device model, Android version, Jude version, and locale. ' +
      'Use this before guessing device context.',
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
    name: 'list_notifications',
    description:
      'List currently active phone notifications, newest first, with a key, app, title, and short ' +
      'text. Needs notification access. One-time codes are redacted. Do not read every entry aloud; ' +
      'summarize when the user asks.',
    inputSchema: {
      type: 'object',
      properties: {
        limit: {
          type: 'integer',
          minimum: 1,
          maximum: 20,
          description: 'Maximum notifications to return (default 10).',
        },
      },
      additionalProperties: false,
    },
  },
  {
    name: 'dismiss_notification',
    description:
      'Dismiss one active, clearable notification by the key from list_notifications. Ongoing ' +
      'notifications and unknown keys are rejected.',
    inputSchema: {
      type: 'object',
      properties: {
        key: { type: 'string', minLength: 1, maxLength: 500, description: 'Key from list_notifications.' },
      },
      required: ['key'],
      additionalProperties: false,
    },
  },
  {
    name: 'media_status',
    description:
      'Report the current media session: app, title, artist, album, whether it is playing, and the ' +
      'transport controls it offers. Returns "nothing is playing" when there is no session. Never ' +
      'starts playback.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  },
  {
    name: 'media_control',
    description:
      'Control the current media session: play, pause, next, previous, or stop. Needs notification ' +
      'access. Never start playback unless the user explicitly asks; a paused session is the normal ' +
      'case. Returns the action taken and the resulting playing state.',
    inputSchema: {
      type: 'object',
      properties: {
        action: { type: 'string', enum: ['play', 'pause', 'next', 'previous', 'stop'] },
      },
      required: ['action'],
      additionalProperties: false,
    },
  },
  {
    name: 'set_dnd',
    description:
      'Set the Do Not Disturb mode: off, priority, alarms, or none (total silence). Needs ' +
      'Do Not Disturb access and always asks for confirmation first. Returns the actual mode read ' +
      'back from Android.',
    inputSchema: {
      type: 'object',
      properties: {
        mode: { type: 'string', enum: ['off', 'priority', 'alarms', 'none'] },
      },
      required: ['mode'],
      additionalProperties: false,
    },
    confirm: true,
  },
  {
    name: 'search_contacts',
    description:
      'Search the phone address book by name or number. Returns display names with a few phone ' +
      'numbers and email addresses. Needs contacts permission.',
    inputSchema: {
      type: 'object',
      properties: {
        query: { type: 'string', minLength: 1, maxLength: 80 },
        limit: { type: 'integer', minimum: 1, maximum: 10, description: 'Maximum contacts (default 5).' },
      },
      required: ['query'],
      additionalProperties: false,
    },
  },
  {
    name: 'call_contact',
    description:
      'Place a phone call. Provide a contact name, a number, or both. Resolves exactly one number; ' +
      'if several contacts or numbers match it returns candidates and nothing is dialed. Always ' +
      'asks for confirmation first and needs phone-call permission.',
    inputSchema: {
      type: 'object',
      properties: {
        name: { type: 'string', minLength: 1, maxLength: 80, description: 'Contact name, e.g. "Anna".' },
        number: { type: 'string', minLength: 1, maxLength: 40, description: 'Phone number as digits or +.' },
      },
      additionalProperties: false,
    },
    confirm: true,
  },
  {
    name: 'compose_sms',
    description:
      'Open the SMS app with a recipient and body prefilled. Never sends the message; the user ' +
      'presses send. Needs Jude open on screen. Optional name or number resolves the recipient; an ' +
      'ambiguous name returns candidates.',
    inputSchema: {
      type: 'object',
      properties: {
        name: { type: 'string', maxLength: 80, description: 'Contact name to resolve.' },
        number: { type: 'string', maxLength: 40, description: 'Phone number; use with or without a name.' },
        body: { type: 'string', maxLength: 2000, description: 'Draft message body.' },
      },
      additionalProperties: false,
    },
  },
  {
    name: 'compose_email',
    description:
      'Open the mail app with recipient, subject, and body prefilled. Never sends the email; the ' +
      'user presses send. Needs Jude open on screen.',
    inputSchema: {
      type: 'object',
      properties: {
        to: { type: 'string', minLength: 3, maxLength: 254, description: 'Recipient email address.' },
        subject: { type: 'string', maxLength: 200 },
        body: { type: 'string', maxLength: 2000 },
      },
      required: ['to'],
      additionalProperties: false,
    },
  },
  {
    name: 'open_maps',
    description:
      'Open a map search or place in Google Maps, e.g. a shop, address, or "coffee near me". ' +
      'Set navigate to true only when the user explicitly asks to navigate or start directions; ' +
      'that starts turn-by-turn navigation instead of showing a search. Needs Jude open on screen. ' +
      'Jude cannot read the route back.',
    inputSchema: {
      type: 'object',
      properties: {
        query: {
          type: 'string',
          minLength: 1,
          maxLength: 200,
          description: 'Search query or destination address or place name.',
        },
        navigate: {
          type: 'boolean',
          description:
            'Start navigation to query instead of only opening its search. Only when the user ' +
            'explicitly asks to navigate.',
        },
        mode: {
          type: 'string',
          enum: ['driving', 'walking', 'cycling', 'transit'],
          description: 'Travel mode for navigation (default driving).',
        },
      },
      required: ['query'],
      additionalProperties: false,
    },
  },
  {
    name: 'spotify_status',
    description:
      'Report the Spotify integration state: configured (client ID present), authenticated, the ' +
      'active playback device, current track, artist, album, and whether it is playing. Never ' +
      'changes playback or makes sound.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  },
  {
    name: 'spotify_search',
    description:
      'Search Spotify for a track, album, artist, or playlist. When Spotify is connected, returns ' +
      'matching names, artists, Spotify URIs, and ids. When it is not configured or not ' +
      'authenticated, opens the installed Spotify app on the search screen and says so, so the ' +
      'user can pick a result. Never starts playback.',
    inputSchema: {
      type: 'object',
      properties: {
        query: { type: 'string', minLength: 1, maxLength: 200 },
        type: { type: 'string', enum: ['track', 'album', 'artist', 'playlist'] },
        limit: { type: 'integer', minimum: 1, maximum: 10, description: 'Results per type (default 5).' },
      },
      required: ['query'],
      additionalProperties: false,
    },
  },
  {
    name: 'spotify_play',
    description:
      'Start Spotify playback for a search query or an explicit Spotify URI. Resolves the query ' +
      'to the top matching track, then album, then artist, sends the play command, and reads the ' +
      'player back before reporting success. Requires a connected Spotify account; when Spotify ' +
      'is not configured or not authenticated it returns a clear error and plays nothing. Only ' +
      'use it when the user explicitly asks to play something.',
    inputSchema: {
      type: 'object',
      properties: {
        query: { type: 'string', maxLength: 200, description: 'Track, album, or artist to play.' },
        uri: { type: 'string', maxLength: 300, description: 'Explicit spotify: URI, e.g. spotify:track:…' },
      },
      additionalProperties: false,
    },
  },
  {
    name: 'spotify_pause',
    description:
      'Pause the current Spotify playback through the Web API and verify the player state. ' +
      'Requires a connected account and an active device.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  },
  {
    name: 'spotify_next',
    description:
      'Skip to the next Spotify track and read the player back to verify the track changed. ' +
      'Requires a connected account and an active device.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  },
  {
    name: 'spotify_previous',
    description:
      'Go back to the previous Spotify track and read the player back to verify the track ' +
      'changed. Requires a connected account and an active device.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  },
  {
    name: 'spotify_open',
    description:
      'Open the Spotify app, or its search screen for a query. Only opens the app; it never ' +
      'starts playback. Needs Jude open on screen.',
    inputSchema: {
      type: 'object',
      properties: {
        query: { type: 'string', maxLength: 200, description: 'Optional search to prefill.' },
      },
      additionalProperties: false,
    },
  },
  {
    name: 'request_confirmation',
    description:
      'Ask the user to approve a Google write. Shows an Allow / Cancel sheet on the phone and waits ' +
      'for the answer (about two minutes). Use it before sending mail, changing the calendar, or ' +
      'creating a document. Do not use it before phone_call_contact or phone_set_dnd: those tools ' +
      'show their own sheet automatically. Compose SMS/email tools only draft and never send, so ' +
      'they need no confirmation. Fill fields with one label/value row per critical fact instead of ' +
      'packing everything into message, and set allowLabel to the verb of the write. Proceed only ' +
      'when allowed is true; if it is false, do not perform the action.',
    inputSchema: {
      type: 'object',
      properties: {
        title: {
          type: 'string',
          minLength: 1,
          maxLength: 80,
          description: 'Short action title, e.g. "Send the invoice email".',
        },
        message: {
          type: 'string',
          maxLength: 300,
          description:
            'Optional one-sentence summary of what will happen. Use fields for the critical ' +
            'facts instead of packing them into this sentence.',
        },
        kind: {
          type: 'string',
          maxLength: 24,
          description: 'Optional category shown above the title, e.g. "Email", "Calendar", "Document".',
        },
        fields: {
          type: 'array',
          maxItems: 8,
          description:
            'Labelled facts rendered as form rows. Use one row per critical fact: recipient, ' +
            'subject, event title, start time, document title, amount.',
          items: {
            type: 'object',
            properties: {
              label: {
                type: 'string',
                minLength: 1,
                maxLength: 24,
                description: 'Row label, e.g. "To", "Subject", "Start".',
              },
              value: {
                type: 'string',
                minLength: 1,
                maxLength: 160,
                description: 'Row value exactly as the user should see it.',
              },
            },
            required: ['label', 'value'],
            additionalProperties: false,
          },
        },
        note: {
          type: 'string',
          maxLength: 200,
          description: 'Optional caution shown in small print, e.g. "This cannot be undone."',
        },
        allowLabel: {
          type: 'string',
          maxLength: 24,
          description: 'Optional button verb, e.g. "Send", "Create", "Delete". Defaults to "Allow".',
        },
      },
      required: ['title'],
      additionalProperties: false,
    },
    // Never confirmed again: this tool is the confirmation.
  },
]
