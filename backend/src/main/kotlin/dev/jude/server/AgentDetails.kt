package dev.jude.server

import dev.jude.contracts.ModelSelection

/** The agent facts this backend reads from `/api/agent`. */
data class AgentDetails(val model: ModelSelection?, val steps: Int?)
